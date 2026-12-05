import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import {readFileSync} from 'node:fs';
import {isDeepStrictEqual} from 'node:util';
import {gunzipSync} from 'node:zlib';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import {run} from '../recovery/process.mjs';
import {hash} from './postgres-c51-adjudication.mjs';
import {validateC64Runtime} from './postgres-c64-adjudication.mjs';

// C69 = accepted C64 PostgreSQL 17.12 + official Debian OpenSSL 3.5.10-1~deb13u1 (DSA for CVE-2026-107494
// and CVE-2026-124709). Only the decisions C64 itself inherited from the C58 receipt carry over; the C64
// OpenSSL QUIC review does not, so any OpenSSL finding of the candidate stays blocking.
export const C69_LABEL = 'postgres-c69-openssl-deb13u1';
export const C69_PARENT = 'ghcr.io/claidd/otziv-security@sha256:424d740556e05b53387471e87ce10c8e11399bef1b2f97aad294dd9c955a9052';
export const C69_PARENT_CONFIG = 'sha256:3b23eda4460c197a4843e151e00862f8d21f102acc92fbac4aeae7b8a1e546b6';
const root = new URL('./',import.meta.url);
const PARENT_RUNTIME = 'f41af1e20ecda5f7d609f6d7cad856f9067a1ad75af10515490d4421289da7c9';
const PARENT_REPORT = 'e9ddde72894bb94f7ea61b99f2c050b449da94cee9c75c99a8d0958848c339e1';
const PARENT_RECEIPT = '5c5895cb3b3a38c2c028f0ed86e578db7371b0348f3eaa1d867d68874f3c5044';
const PARENT_REVISION = '5c05ea9dc719781f31c690ae22b8a430863609d4';
const ORIGIN_RECEIPT = '7f60e10cfc9ea6a48e7f0672e2755760909b0cacaebc3e8747b2182eeff19d1c';
const PACKAGES = '6895a142a7ee8017ab703c7ee6539ade74cdc13891acd38b80aca44fa27d65b2';
const STATUS = 'var/lib/dpkg/status';
const VERSION = '3.5.10-1~deb13u1';
const PREVIOUS = '3.5.7-1~deb13u3';
const OPENSSL = ['libssl3t64','openssl-provider-legacy','openssl'];
const key = finding => [finding.PkgName,finding.InstalledVersion,finding.VulnerabilityID].join('|');
const parentBytes = readFileSync(new URL('proofs/c64-postgres/publication/vulnerabilities.adjudications.json',root));
assert.equal(hash(parentBytes),PARENT_RECEIPT);
const parentReceipt = JSON.parse(parentBytes).postgres;
const originBytes = readFileSync(new URL('proofs/c58-postgres/publication/vulnerabilities.adjudications.json',root));
assert.equal(hash(originBytes),ORIGIN_RECEIPT);
// The inherited not_affected decisions lapse with the review they came from.
export const C69_REVIEW_UNTIL = JSON.parse(originBytes).postgres.validUntil;
assert.equal(C69_REVIEW_UNTIL,'2027-01-01T00:00:00Z');
const priorKeys = new Map(parentReceipt.decisions.filter(d=>d.sourceReceiptSha256===ORIGIN_RECEIPT)
  .map(d=>[[d.package,d.version,d.cve].join('|'),d]));
assert.ok(priorKeys.size>0 && [...priorKeys.values()].every(d=>!OPENSSL.includes(d.package)),'postgres_c69_inherited_scope');
const packageRecords = text => new Map(text.trimEnd().split('\n\n').filter(Boolean).map((record,index)=>[
  /^Package: (.+)$/m.exec(record)?.[1] || '__other_' + index,record]));
const conffileBlock = record => /^Conffiles:\n(?: .+\n?)+/m.exec(record)?.[0].trimEnd() || null;

async function verifiedParent() {
  const bytes = await readFile(new URL('proofs/c64-postgres/publication/vulnerabilities.runtime-c64.json.gz',root));
  assert.equal(hash(bytes),PARENT_RUNTIME);
  const raw = await readFile(new URL('proofs/c64-postgres/publication/vulnerabilities.json',root));
  assert.equal(hash(raw),PARENT_REPORT);
  const report = JSON.parse(raw), runtime = JSON.parse(gunzipSync(bytes));
  assert.equal(report.Metadata.ImageID,C69_PARENT_CONFIG);
  assert.equal(report.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision'],PARENT_REVISION);
  // The C64 runtime is verified again against its own C58 parent; the lapsed C64 QUIC review is not reused.
  const changed = await validateC64Runtime(runtime,report,PARENT_REVISION);
  assert.deepEqual([parentReceipt.schema,parentReceipt.status,parentReceipt.runtimeProofSha256,parentReceipt.rawReportSha256,
    parentReceipt.immutableImageId],['otziv-postgres-c64-adjudication-v1','EXACT_RUNTIME_VERIFIED',PARENT_RUNTIME,PARENT_REPORT,
    runtime.candidate.reference]);
  assert.deepEqual(parentReceipt.changedFiles,changed);
  return runtime.candidate;
}

export async function validateC69Runtime(runtime, report, revision) {
  const before = await verifiedParent(), after = runtime.candidate;
  const packageBytes = await readFile(new URL('c69-postgres-os-packages.json',root));
  assert.equal(hash(packageBytes),PACKAGES);
  const packages = JSON.parse(packageBytes);
  assert.equal(packages.parent,C69_PARENT);
  assert.deepEqual(packages.packages.map(p=>p.package),OPENSSL);
  assert.equal(runtime.schema,'otziv-postgres-c69-inspection-v1');
  assert.equal(runtime.inspectedBinaryExecuted,false);
  assert.equal(runtime.inspectorSha256,hash(await readFile(new URL('postgres-c69-inspection.py',root))));
  assert.equal(runtime.inheritedInspectorSha256,hash(await readFile(new URL('postgres-c64-inspection.py',root))));
  assert.equal(runtime.baseInspectorSha256,hash(await readFile(new URL('postgres-c58-inspection.py',root))));
  assert.equal(after.containerExecuted,false);
  assert.ok([after.reference,report.Metadata.ImageID].includes(after.imageId));
  assert.deepEqual(after.rootfs,report.Metadata.ImageConfig.rootfs.diff_ids);
  assert.deepEqual(after.rootfs.slice(0,before.rootfs.length),before.rootfs);
  assert.ok(after.rootfs.length>before.rootfs.length);
  assert.match(revision,/^[a-f0-9]{40}$/);
  const configuration = structuredClone(before.configuration);
  configuration.Labels = {...configuration.Labels,'com.otziv.publication.revision':revision,
    'com.otziv.security.proof':C69_LABEL,'otziv.openssl':VERSION};
  assert.deepEqual({...after.configuration,User:after.configuration.User || ''},
    {...configuration,User:configuration.User || ''},'postgres_c69_configuration_changed');
  for (const [field,value] of Object.entries(after.configuration))
    assert.deepEqual(report.Metadata.ImageConfig.config[field] || null,value || null);
  for (const image of [before,after]) for (const [path,text] of Object.entries(image.captured))
    assert.equal(image.inventory[path]?.sha256,hash(text),'postgres_c69_captured_metadata');
  const old = packageRecords(before.captured[STATUS]), next = packageRecords(after.captured[STATUS]);
  const allowed = new Set([STATUS]);
  for (const pkg of packages.packages) {
    assert.equal(pkg.version,VERSION);
    assert.equal(pkg.previousVersion,PREVIOUS);
    assert.equal(pkg.architecture,'amd64');
    assert.equal(pkg.sha256,pkg.signedArchiveIndex.sha256);
    assert.equal(pkg.bytes,pkg.signedArchiveIndex.size);
    assert.ok(pkg.url.startsWith('https://deb.debian.org/debian-security/pool/updates/main/o/openssl/'));
    assert.ok(pkg.url.endsWith('/'+pkg.signedArchiveIndex.filename.split('/').at(-1)));
    assert.match(old.get(pkg.package),new RegExp('^Version: '+PREVIOUS.replace(/[.+~]/g,'\\$&')+'$','m'));
    assert.match(next.get(pkg.package),new RegExp('^Version: '+VERSION.replace(/[.+~]/g,'\\$&')+'$','m'));
    assert.match(next.get(pkg.package),/^Status: install ok installed$/m);
    // Conffiles keep their dpkg record only because the files themselves are unchanged.
    assert.equal(conffileBlock(next.get(pkg.package)),conffileBlock(old.get(pkg.package)),'postgres_c69_conffile_record');
    for (const path of pkg.conffiles) {
      const file = path.replace(/^\//,'');
      assert.ok(before.inventory[file]?.sha256);
      assert.deepEqual(after.inventory[file],before.inventory[file],'postgres_c69_conffile_changed:'+file);
      assert.equal(after.inventory[file].sha256,pkg.payload[file].sha256);
    }
    old.delete(pkg.package); next.delete(pkg.package);
    for (const [path,row] of Object.entries(pkg.payload)) {
      if (row.kind!=='directory') assert.deepEqual(after.inventory[path],row,'postgres_c69_package_payload:'+path);
      allowed.add(path);
    }
    const stem = 'var/lib/dpkg/info/' + pkg.dpkgInfoName + '.';
    for (const [path,row] of Object.entries(pkg.control)) if (path!=='control') {
      if (row.kind!=='directory') assert.deepEqual(after.inventory[stem+path],row,'postgres_c69_package_control:'+path);
      allowed.add(stem+path);
    }
    const list = stem+'list'; allowed.add(list);
    const listed = after.captured[list].trimEnd().split('\n').map(x=>x.replace(/^\//,'').replace(/^\.$/,'')).filter(Boolean).sort();
    assert.deepEqual(listed,Object.keys(pkg.payload).sort(),'postgres_c69_package_file_list');
  }
  assert.deepEqual(next,old,'postgres_c69_unrelated_package_changed');
  const changed = [...new Set([...Object.keys(before.inventory),...Object.keys(after.inventory)])]
    .filter(path=>!isDeepStrictEqual(before.inventory[path],after.inventory[path]));
  assert.ok(changed.every(path=>allowed.has(path)),'postgres_c69_unrelated_file_changed');
  for (const path of ['usr/bin/openssl','usr/lib/x86_64-linux-gnu/libssl.so.3','usr/lib/x86_64-linux-gnu/libcrypto.so.3',
    'usr/lib/x86_64-linux-gnu/ossl-modules/legacy.so'])
    assert.notEqual(before.inventory[path].sha256,after.inventory[path].sha256,'postgres_c69_openssl_not_replaced:'+path);
  assert.deepEqual(Object.keys(runtime.elfImports).sort(),['usr/local/pgsql/bin/postgres','usr/local/pgsql/lib/libpq.so.5.17']);
  for (const [path,proof] of Object.entries(runtime.elfImports)) {
    assert.equal(proof.sha256,after.inventory[path].sha256);
    assert.equal(proof.sha256,before.inventory[path].sha256);
    const symbols = proof.undefinedDynamicSymbols;
    assert.deepEqual(symbols,[...new Set(symbols)].sort());
    assert.ok(symbols.includes('TLS_method') && symbols.includes('SSL_CTX_new'));
    assert.ok(!symbols.some(s=>/QUIC|quic/.test(s)),'postgres_c69_quic_surface_changed');
  }
  assert.deepEqual(after.configuration.ExposedPorts,{'5432/tcp':{}});
  assert.deepEqual(after.configuration.Cmd,['postgres']);
  return changed.sort();
}

export const c69ReviewOpen = (now = new Date()) => now < new Date(C69_REVIEW_UNTIL);

export async function c69Receipt(report, bytes, id, runtimeBytes, revision) {
  const runtime = JSON.parse(gunzipSync(runtimeBytes));
  assert.equal(runtime.candidate.reference,id);
  const changedFiles = await validateC69Runtime(runtime,report,revision);
  assert.ok(c69ReviewOpen(),'postgres_c69_inherited_review_expired');
  const decisions=[];
  for (const [resultIndex,section] of report.Results.entries()) for (const [findingIndex,f] of (section.Vulnerabilities||[]).entries()) {
    const parent = priorKeys.get(key(f));
    if (parent && section.Class==='os-pkgs' && section.Type==='debian' && f.DataSource?.ID==='debian'
        && ['HIGH','CRITICAL'].includes(f.Severity) && Boolean(f.FixedVersion)===parent.fixedHighOrCritical)
      decisions.push({...parent,resultIndex,findingIndex,sourceReceiptSha256:PARENT_RECEIPT,originReceiptSha256:ORIGIN_RECEIPT});
  }
  return {schema:'otziv-postgres-c69-adjudication-v1',status:'EXACT_RUNTIME_VERIFIED',rawReportModified:false,
    rawReportSha256:hash(bytes),imageConfigId:report.Metadata.ImageID,immutableImageId:id,runtimeProofSha256:hash(runtimeBytes),
    parentRuntimeSha256:PARENT_RUNTIME,parentReceiptSha256:PARENT_RECEIPT,packageInventorySha256:PACKAGES,
    validUntil:C69_REVIEW_UNTIL,changedFiles,decisions};
}

export async function adjudicateC69(report,bytes,id,scratch) {
  const output=join(scratch,'postgres-runtime-c69.json.gz');
  try {
    await run(process.platform==='win32'?'python':'python3',['-B',fileURLToPath(new URL('postgres-c69-inspection.py',root)),
      '--candidate',id,'--output',output,'--temporary-directory',scratch],{timeoutMs:600000});
    return await c69Receipt(report,bytes,id,await readFile(output),report.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision']);
  } catch (error) { return {schema:'otziv-postgres-c69-adjudication-v1',status:'REJECTED',decisions:[],reason:String(error.message).split('\n')[0].slice(0,180)}; }
}

export function effectiveC69Summary(summary,receipt) {
  if (receipt.status!=='EXACT_RUNTIME_VERIFIED') return {...summary,result:'FAIL'};
  assert.equal(receipt.parentRuntimeSha256,PARENT_RUNTIME);
  assert.equal(receipt.parentReceiptSha256,PARENT_RECEIPT);
  assert.equal(receipt.packageInventorySha256,PACKAGES);
  assert.equal(receipt.validUntil,C69_REVIEW_UNTIL);
  assert.ok(c69ReviewOpen(),'postgres_c69_inherited_review_expired');
  let fixed=summary.blockingFixedHighOrCritical, unfixed=summary.unfixedHighOrCritical;
  for (const d of receipt.decisions) {
    assert.deepEqual([d.sourceReceiptSha256,d.originReceiptSha256],[PARENT_RECEIPT,ORIGIN_RECEIPT]);
    assert.ok(!OPENSSL.includes(d.package),'postgres_c69_openssl_never_inherited');
    const p=priorKeys.get([d.package,d.version,d.cve].join('|'));
    assert.ok(p);
    assert.deepEqual([d.state,d.fixedHighOrCritical,d.unfixedHighOrCritical],[p.state,p.fixedHighOrCritical,p.unfixedHighOrCritical]);
    fixed-=Number(d.fixedHighOrCritical); unfixed-=Number(d.unfixedHighOrCritical);
  }
  assert.ok(fixed>=0 && unfixed>=0);
  return {...summary,effectiveBlockingFixedHighOrCritical:fixed,effectiveUnfixedHighOrCritical:unfixed,
    adjudicatedPostgresFixedHighOrCritical:summary.blockingFixedHighOrCritical-fixed,
    adjudicatedPostgresUnfixedHighOrCritical:summary.unfixedHighOrCritical-unfixed,
    unresolvedRiskReview:unfixed?'REQUIRED':'NONE',result:fixed || unfixed?'FAIL':'PASS'};
}
