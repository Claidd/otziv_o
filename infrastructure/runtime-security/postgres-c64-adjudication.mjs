import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import {readFileSync} from 'node:fs';
import {isDeepStrictEqual} from 'node:util';
import {gunzipSync} from 'node:zlib';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import {run} from '../recovery/process.mjs';
import {c58Receipt} from './postgres-c58-adjudication.mjs';
import {hash} from './postgres-c51-adjudication.mjs';

export const C64_LABEL = 'postgres-c64-zstd-deb13u1';
export const C64_PARENT = 'ghcr.io/claidd/otziv-security@sha256:b3eb812fca1c3e2d09a033f0059a5b8b66bf3d6567c5ad09d12c4e4d7bd4a21c';
export const C64_PARENT_CONFIG = 'sha256:d3b2cea02e207999057ee0874c287dd2c4e973ccd1425f977bb6f4c25eab47ee';
const root = new URL('./',import.meta.url);
const PARENT_RUNTIME = 'e40356f7e18e9220cf1e6495e0af78116ce89aa27d74d9ccd1b191a86d638252';
const PARENT_REPORT = 'c3fe503e43f1d10803a0f1e50b5a37a84161be8b070f4e45abdff8c251f3fc51';
const PARENT_RECEIPT = '7f60e10cfc9ea6a48e7f0672e2755760909b0cacaebc3e8747b2182eeff19d1c';
const PACKAGES = '79defb04af18aceecf6a2360969f70b2c140bdeeef05857ec35ebda4aa44cbe5';
const STATUS = 'var/lib/dpkg/status';
const VERSION = '1.5.7+dfsg-1+deb13u1';
const QUIC_CVES = new Set(['CVE-2026-107494','CVE-2026-124709']);
const SSL_PACKAGES = new Set(['libssl3t64','openssl','openssl-provider-legacy']);
const REVIEW_UNTIL = '2026-12-02T00:00:00Z';
const PG_PROTOCOL = 'https://www.postgresql.org/docs/17/protocol.html';
const advisory = cve => 'https://openssl-library.org/news/secadv/' + (cve==='CVE-2026-107494'?'20261124':'20261117') + '.txt';
const key = finding => [finding.PkgName,finding.InstalledVersion,finding.VulnerabilityID].join('|');
const priorBytes = readFileSync(new URL('proofs/c58-postgres/publication/vulnerabilities.adjudications.json',root));
assert.equal(hash(priorBytes),PARENT_RECEIPT);
const priorKeys = new Map(JSON.parse(priorBytes).postgres.decisions.map(d=>[[d.package,d.version,d.cve].join('|'),d]));
const packageRecords = text => new Map(text.trimEnd().split('\n\n').filter(Boolean).map((record,index)=>[
  /^Package: (.+)$/m.exec(record)?.[1] || '__other_' + index,record]));

async function verifiedParent() {
  const bytes = await readFile(new URL('proofs/c58-postgres/publication/vulnerabilities.runtime-c58.json.gz',root));
  assert.equal(hash(bytes),PARENT_RUNTIME);
  const raw = await readFile(new URL('proofs/c58-postgres/publication/vulnerabilities.json',root));
  assert.equal(hash(raw),PARENT_REPORT);
  const report = JSON.parse(raw);
  assert.deepEqual(await c58Receipt(report,raw,C64_PARENT_CONFIG,bytes,
    report.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision']),JSON.parse(priorBytes).postgres);
  return JSON.parse(gunzipSync(bytes)).candidate;
}

export async function validateC64Runtime(runtime, report, revision) {
  const before = await verifiedParent(), after = runtime.candidate;
  const packageBytes = await readFile(new URL('c64-postgres-os-packages.json',root));
  assert.equal(hash(packageBytes),PACKAGES);
  const packages = JSON.parse(packageBytes);
  assert.equal(packages.parent,C64_PARENT);
  assert.deepEqual(packages.packages.map(p=>p.package),['libzstd1','zstd']);
  assert.equal(runtime.schema,'otziv-postgres-c64-inspection-v1');
  assert.equal(runtime.inspectedBinaryExecuted,false);
  assert.equal(runtime.inspectorSha256,hash(await readFile(new URL('postgres-c64-inspection.py',root))));
  assert.equal(runtime.inheritedInspectorSha256,hash(await readFile(new URL('postgres-c58-inspection.py',root))));
  assert.equal(after.containerExecuted,false);
  assert.ok([after.reference,report.Metadata.ImageID].includes(after.imageId));
  assert.deepEqual(after.rootfs,report.Metadata.ImageConfig.rootfs.diff_ids);
  assert.deepEqual(after.rootfs.slice(0,before.rootfs.length),before.rootfs);
  assert.ok(after.rootfs.length>before.rootfs.length);
  assert.match(revision,/^[a-f0-9]{40}$/);
  const configuration = structuredClone(before.configuration);
  configuration.Labels = {...configuration.Labels,'com.otziv.publication.revision':revision,
    'com.otziv.security.proof':C64_LABEL,'otziv.zstd':VERSION};
  assert.deepEqual({...after.configuration,User:after.configuration.User || ''},
    {...configuration,User:configuration.User || ''},'postgres_c64_configuration_changed');
  for (const [field,value] of Object.entries(after.configuration))
    assert.deepEqual(report.Metadata.ImageConfig.config[field] || null,value || null);
  for (const image of [before,after]) for (const [path,text] of Object.entries(image.captured))
    assert.equal(image.inventory[path]?.sha256,hash(text),'postgres_c64_captured_metadata');
  const old = packageRecords(before.captured[STATUS]), next = packageRecords(after.captured[STATUS]);
  const allowed = new Set([STATUS]);
  for (const pkg of packages.packages) {
    assert.equal(pkg.version,VERSION);
    assert.equal(pkg.previousVersion,'1.5.7+dfsg-1');
    assert.equal(pkg.architecture,'amd64');
    assert.equal(pkg.sha256,pkg.signedArchiveIndex.sha256);
    assert.equal(pkg.bytes,pkg.signedArchiveIndex.size);
    assert.ok(pkg.url.startsWith('https://deb.debian.org/debian-security/pool/updates/main/libz/libzstd/'));
    assert.match(old.get(pkg.package),/^Version: 1\.5\.7\+dfsg-1$/m);
    assert.match(next.get(pkg.package),/^Version: 1\.5\.7\+dfsg-1\+deb13u1$/m);
    assert.match(next.get(pkg.package),/^Status: install ok installed$/m);
    old.delete(pkg.package); next.delete(pkg.package);
    for (const [path,row] of Object.entries(pkg.payload)) {
      if (row.kind!=='directory') assert.deepEqual(after.inventory[path],row,'postgres_c64_package_payload:'+path);
      allowed.add(path);
    }
    const stem = 'var/lib/dpkg/info/' + pkg.dpkgInfoName + '.';
    for (const [path,row] of Object.entries(pkg.control)) if (path!=='control') {
      if (row.kind!=='directory') assert.deepEqual(after.inventory[stem+path],row,'postgres_c64_package_control:'+path);
      allowed.add(stem+path);
    }
    const list = stem+'list'; allowed.add(list);
    const listed = after.captured[list].trimEnd().split('\n').map(x=>x.replace(/^\//,'').replace(/^\.$/,'')).filter(Boolean).sort();
    assert.deepEqual(listed,Object.keys(pkg.payload).sort(),'postgres_c64_package_file_list');
  }
  assert.deepEqual(next,old,'postgres_c64_unrelated_package_changed');
  const changed = [...new Set([...Object.keys(before.inventory),...Object.keys(after.inventory)])]
    .filter(path=>!isDeepStrictEqual(before.inventory[path],after.inventory[path]));
  assert.ok(changed.every(path=>allowed.has(path)),'postgres_c64_unrelated_file_changed');
  for (const path of ['usr/bin/zstd','usr/lib/x86_64-linux-gnu/libzstd.so.1.5.7'])
    assert.notEqual(before.inventory[path].sha256,after.inventory[path].sha256);
  assert.deepEqual(Object.keys(runtime.elfImports).sort(),['usr/local/pgsql/bin/postgres','usr/local/pgsql/lib/libpq.so.5.17']);
  for (const [path,proof] of Object.entries(runtime.elfImports)) {
    assert.equal(proof.sha256,after.inventory[path].sha256);
    assert.equal(proof.sha256,before.inventory[path].sha256);
    const symbols = proof.undefinedDynamicSymbols;
    assert.deepEqual(symbols,[...new Set(symbols)].sort());
    assert.ok(symbols.includes('TLS_method') && symbols.includes('SSL_CTX_new'));
    assert.ok(!symbols.some(s=>/QUIC|quic/.test(s)),'postgres_c64_quic_surface_changed');
  }
  assert.deepEqual(after.configuration.ExposedPorts,{'5432/tcp':{}});
  assert.deepEqual(after.configuration.Cmd,['postgres']);
  return changed.sort();
}

export async function c64Receipt(report, bytes, id, runtimeBytes, revision) {
  const runtime = JSON.parse(gunzipSync(runtimeBytes));
  assert.equal(runtime.candidate.reference,id);
  const changedFiles = await validateC64Runtime(runtime,report,revision);
  assert.ok(new Date()<new Date(REVIEW_UNTIL),'postgres_c64_quic_review_expired');
  const decisions=[];
  for (const [resultIndex,section] of report.Results.entries()) for (const [findingIndex,f] of (section.Vulnerabilities||[]).entries()) {
    const parent = priorKeys.get(key(f));
    if (parent && section.Class==='os-pkgs' && section.Type==='debian' && f.DataSource?.ID==='debian'
        && ['HIGH','CRITICAL'].includes(f.Severity) && Boolean(f.FixedVersion)===parent.fixedHighOrCritical)
      decisions.push({...parent,resultIndex,findingIndex,sourceReceiptSha256:PARENT_RECEIPT});
    else if (section.Class==='os-pkgs' && section.Type==='debian' && f.DataSource?.ID==='debian'
        && SSL_PACKAGES.has(f.PkgName) && f.InstalledVersion==='3.5.7-1~deb13u3'
        && QUIC_CVES.has(f.VulnerabilityID) && !f.FixedVersion && ['HIGH','CRITICAL'].includes(f.Severity))
      decisions.push({resultIndex,findingIndex,package:f.PkgName,version:f.InstalledVersion,cve:f.VulnerabilityID,
        state:'quic_not_used_by_unchanged_postgres_entrypoint',advisory:advisory(f.VulnerabilityID),protocol:PG_PROTOCOL,
        fixedHighOrCritical:false,unfixedHighOrCritical:true});
  }
  return {schema:'otziv-postgres-c64-adjudication-v1',status:'EXACT_RUNTIME_VERIFIED',rawReportModified:false,
    rawReportSha256:hash(bytes),imageConfigId:report.Metadata.ImageID,immutableImageId:id,runtimeProofSha256:hash(runtimeBytes),
    parentRuntimeSha256:PARENT_RUNTIME,parentReceiptSha256:PARENT_RECEIPT,packageInventorySha256:PACKAGES,
    validUntil:REVIEW_UNTIL,changedFiles,decisions};
}

export async function adjudicateC64(report,bytes,id,scratch) {
  const output=join(scratch,'postgres-runtime-c64.json.gz');
  try {
    await run(process.platform==='win32'?'python':'python3',['-B',fileURLToPath(new URL('postgres-c64-inspection.py',root)),
      '--candidate',id,'--output',output,'--temporary-directory',scratch],{timeoutMs:600000});
    return await c64Receipt(report,bytes,id,await readFile(output),report.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision']);
  } catch (error) { return {schema:'otziv-postgres-c64-adjudication-v1',status:'REJECTED',decisions:[],reason:String(error.message).split('\n')[0].slice(0,180)}; }
}

export function effectiveC64Summary(summary,receipt) {
  if (receipt.status!=='EXACT_RUNTIME_VERIFIED') return {...summary,result:'FAIL'};
  assert.equal(receipt.parentRuntimeSha256,PARENT_RUNTIME);
  assert.equal(receipt.parentReceiptSha256,PARENT_RECEIPT);
  assert.equal(receipt.packageInventorySha256,PACKAGES);
  assert.equal(receipt.validUntil,REVIEW_UNTIL);
  assert.ok(new Date()<new Date(receipt.validUntil));
  let fixed=summary.blockingFixedHighOrCritical, unfixed=summary.unfixedHighOrCritical;
  for (const d of receipt.decisions) {
    if (d.sourceReceiptSha256) {
      assert.equal(d.sourceReceiptSha256,PARENT_RECEIPT);
      const p=priorKeys.get([d.package,d.version,d.cve].join('|'));
      assert.ok(p);
      assert.deepEqual([d.fixedHighOrCritical,d.unfixedHighOrCritical],[p.fixedHighOrCritical,p.unfixedHighOrCritical]);
    } else {
      assert.ok(SSL_PACKAGES.has(d.package) && QUIC_CVES.has(d.cve));
      assert.equal(d.version,'3.5.7-1~deb13u3');
      assert.equal(d.state,'quic_not_used_by_unchanged_postgres_entrypoint');
      assert.equal(d.advisory,advisory(d.cve)); assert.equal(d.protocol,PG_PROTOCOL);
      assert.deepEqual([d.fixedHighOrCritical,d.unfixedHighOrCritical],[false,true]);
    }
    fixed-=Number(d.fixedHighOrCritical); unfixed-=Number(d.unfixedHighOrCritical);
  }
  assert.ok(fixed>=0 && unfixed>=0);
  return {...summary,effectiveBlockingFixedHighOrCritical:fixed,effectiveUnfixedHighOrCritical:unfixed,
    adjudicatedPostgresFixedHighOrCritical:summary.blockingFixedHighOrCritical-fixed,
    adjudicatedPostgresUnfixedHighOrCritical:summary.unfixedHighOrCritical-unfixed,
    unresolvedRiskReview:unfixed?'REQUIRED':'NONE',result:fixed || unfixed?'FAIL':'PASS'};
}
