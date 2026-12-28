// Additional, expiring reachability checks for the *already activated* PostgreSQL
// image. Keep the C72 publication verifier and all original raw reports intact.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {gunzipSync} from 'node:zlib';
import {join} from 'node:path';
import {hash} from './postgres-c51-adjudication.mjs';
import {adjudicateC72, effectiveC72Summary, checkClientOnly} from './postgres-c72-adjudication.mjs';

const config = 'sha256:9cdc84e241becaba523f500acc7d7f84d14c5107978db5e59597f00ac87723b8';
const index = 'sha256:7389cb21c2e0ebd6b92850c1897401962838904641bd6f16ccf1bd565820a1c7';
const archive = '4c3b8c3ae5e03113701a5e760ca2135573679e212e048a578d04c1651cee43c0';
const until = '2027-01-28T00:00:00Z';
const services = {
  'compose.yaml':'352427372ea8213a9af4397e99261bc2899cb32244b546c436c830c93e100b2b',
  'docker-compose.yaml':'6bbcd833c07127718c4b98cb0f6c879cf977e680f5993bbd7f2493b0e0b31086',
  'compose.prod-local.yaml':'db3b713cf7381dd25c0117b20436fdbf6793d40e4b37bc5aa5b184c992806b47'
};
const kerberosPackages = new Set([
  'libk5crypto3',
  'libkrb5-3',
  'libkrb5support0',
  'libgssapi-krb5-2'
]);
const libc = new Set(['libc6','libc-bin','locales']);
const review = new Map([
  // https://security-tracker.debian.org/tracker/CVE-2026-144715
  ['CVE-2026-144715', [kerberosPackages, '1.22.3+otziv1','vulnerable_implementation_absent']],
  // https://security-tracker.debian.org/tracker/CVE-2026-144713
  ['CVE-2026-144713', [kerberosPackages, '1.22.3+otziv1','vulnerable_code_not_in_execute_path']],
  // https://nvd.nist.gov/vuln/detail/CVE-2026-146838
  ['CVE-2026-146838', [libc, '2.41-12+deb13u6','vulnerable_code_not_in_execute_path']]
]);

function checkScope(id) {
  assert.equal(id,config);
  assert.ok(Date.now()<Date.parse(until),'c72_scope_expired');
  // Reject any new startup options, environment, mounts or image overrides.
  for (const [name,digest] of Object.entries(services)) {
    const text=readFileSync(new URL('../../'+name,import.meta.url),'utf8').replaceAll('\r\n','\n');
    const blocks=[...text.matchAll(/^  keycloak-postgres:\n[\s\S]*?(?=^  [\w-]+:|^\S|(?![\s\S]))/gm)];
    assert.equal(blocks.length,1);
    assert.equal(hash(blocks[0][0].trimEnd()),digest,'c72_postgres_service_changed');
  }
}

export function verifyScope(runtime, imageId) {
  checkScope(imageId);
  const {candidate:image,elfImports}=runtime;
  assert.ok([config,index].includes(image.reference));
  checkClientOnly(image); // no KDB, KDC or kadmind
  // auth_to_local requires realm mapping rules. No krb5.conf, alternate
  // configuration or keytab. PostgreSQL uses its own user maps.
  for (const path of Object.keys(image.inventory)) {
    assert.doesNotMatch(path,/(^|\/)(?:krb5\.conf(?:\.d)?|[^/]*\.keytab|\.k5login)(?:\/|$)/i);
    if (path.startsWith('usr/lib/locale/'))
      assert.match(path,/^usr\/lib\/locale\/(C\.utf8\/.*|locale-archive)$/);
  }
  for(const env of image.configuration.Env)
    assert.doesNotMatch(env,/^(?:KRB5|GSS|LOCPATH=|GCONV_PATH=|LC_)/);
  assert.ok(image.configuration.Env.includes('LANG=en_US.utf8'));
  // localedef --list-archive for these exact bytes: en_US.utf8 only.
  // Charmap sources and iconv modules do not install a CP1255/1258 locale.
  assert.equal(image.inventory['usr/lib/locale/locale-archive']?.sha256,archive);
  for(const path of ['usr/local/pgsql/bin/postgres','usr/local/pgsql/lib/libpq.so.5.17']) {
    const elf=elfImports[path];
    assert.equal(elf.sha256,image.inventory[path].sha256);
    assert.ok(elf.undefinedDynamicSymbols.length);
    for(const symbol of elf.undefinedDynamicSymbols)
      assert.doesNotMatch(symbol,/^(?:gss_localname|gss_authorize_localname|krb5_aname_to_localname|krb5_kuserok|wcrtomb|wcsrtombs)(?:@|$)/);
  }
}

export function additionalFindings(report) {
  const decisions=[];
  for(const [resultIndex,section] of report.Results.entries()) {
    if(section.Type!=='debian'||section.Class!=='os-pkgs') continue;
    for(const [findingIndex,f] of (section.Vulnerabilities||[]).entries()) {
      const rule=review.get(f.VulnerabilityID);
      if(!rule || f.DataSource?.ID!=='debian'||f.FixedVersion||f.Status!=='affected'||f.Severity!=='HIGH'
        ||!rule[0].has(f.PkgName)||f.InstalledVersion!==rule[1]) continue;
      decisions.push({resultIndex,findingIndex,cve:f.VulnerabilityID,package:f.PkgName,version:f.InstalledVersion,
        state:'not_affected',justification:rule[2],fixedHighOrCritical:false,unfixedHighOrCritical:true});
    }
  }
  return decisions;
}

export async function reviewCurrentImage(report,bytes,id,scratch) {
  const receipt=await adjudicateC72(report,bytes,id,scratch);
  if(receipt.status!=='EXACT_RUNTIME_VERIFIED'||receipt.imageConfigId!==config) return receipt;
  return bindScope(bytes,receipt,readFileSync(join(scratch,'postgres-runtime-c72.json.gz')));
}

export function bindScope(bytes,receipt,proof) {
  assert.equal(receipt.status,'EXACT_RUNTIME_VERIFIED');
  assert.equal(receipt.rawReportSha256,hash(bytes));
  const report=JSON.parse(bytes);
  assert.equal(receipt.imageConfigId,report.Metadata.ImageID);
  const extra=additionalFindings(report);
  if(!extra.length) return receipt;
  assert.equal(hash(proof),receipt.runtimeProofSha256);
  verifyScope(JSON.parse(gunzipSync(proof)),report.Metadata.ImageID);
  return {...receipt,scope:{until,archive,services},decisions:[...receipt.decisions,...extra]};
}

export function currentSummary(summary, receipt) {
  if(!receipt.scope) return effectiveC72Summary(summary,receipt);
  checkScope(receipt.imageConfigId);
  assert.deepEqual(receipt.scope,{until,archive,services});
  assert.ok([config,index].includes(receipt.immutableImageId));
  const prior=[],seen=new Set();
  for(const d of receipt.decisions) {
    const rule=review.get(d.cve);
    if(!rule) {prior.push(d);continue;}
    assert.ok(rule[0].has(d.package));
    assert.deepEqual([d.version,d.state,d.justification,d.fixedHighOrCritical,d.unfixedHighOrCritical],
      [rule[1],'not_affected',rule[2],false,true]);
    const key=d.cve+'|'+d.package;
    assert.ok(!seen.has(key),'duplicate scoped review');
    seen.add(key);
  }
  const remaining=summary.unfixedHighOrCritical-seen.size;
  assert.ok(remaining>=0);
  // The original verifier decides pass/fail for every remaining finding and
  // checks the expiry, parent proof, original decisions and unchanged files.
  const verified=effectiveC72Summary({...summary,unfixedHighOrCritical:remaining},{...receipt,decisions:prior});
  if(receipt.status!=='EXACT_RUNTIME_VERIFIED') return {...verified,...summary,result:'FAIL'};
  return {...verified,unfixedHighOrCritical:summary.unfixedHighOrCritical,
    adjudicatedPostgresUnfixedHighOrCritical:verified.adjudicatedPostgresUnfixedHighOrCritical+seen.size};
}
