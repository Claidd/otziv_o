import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import {readFileSync} from 'node:fs';
import {isDeepStrictEqual} from 'node:util';
import {gunzipSync} from 'node:zlib';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import {run} from '../recovery/process.mjs';
import {hash} from './postgres-c51-adjudication.mjs';
import {validateC69Runtime} from './postgres-c69-adjudication.mjs';
import {verifyRenewedActiveImage, verifyRenewedRuntime, verifyRenewedDecisions,
  postgresReviewRenewalOpen, POSTGRES_REVIEW_RENEWAL_UNTIL, withPostgresReviewRenewal} from './postgres-review-renewal.mjs';

// Inherit only exact, unmodified findings from the time-limited C71 review.
// Verify every changed file against the isolated build of the three pinned Debian archives.
export const C71_LABEL = 'postgres-c71-glibc-deb13u6';
export const C71_PARENT = 'ghcr.io/claidd/otziv-security@sha256:3a51c7d58720b58dd13c5c6a456d4a48eceb2141a823aaddf3f5f1cff9e7a002';
export const C71_PARENT_CONFIG = 'sha256:45ff54807450e7d53da2f9e8b5b27b2adb0afde3bf813eeccb6472f9472e56f1';
const root = new URL('./',import.meta.url);
const PARENT_RUNTIME = '5053f591833ef4959ecd805bf77598ffdae1a88f1e0d7f77d84d23a304036216';
const PARENT_REPORT = 'cb6cd5b3f0a8eb5585120a4608c4544dcdee3511266263341188084064277b1a';
const PARENT_RECEIPT = 'fbee9dd0f681203007f21897becf2eaa3f768ce37bbb1e4a208d9bbbc2c2e717';
const PARENT_REVISION = '145e28706b17372f73fe43c721e32cd6c25dbe9e';
const ORIGIN_RECEIPT = '7f60e10cfc9ea6a48e7f0672e2755760909b0cacaebc3e8747b2182eeff19d1c';
const PACKAGES = 'dcbf9c60ddea60d3c96d0d6702294d05e9a860dab68221070917fce972397917';
const STATUS = 'var/lib/dpkg/status';
const VERSION = '2.41-12+deb13u6';
const PREVIOUS = '2.41-12+deb13u3';
const GLIBC = ['libc6','libc-bin','locales'];
const key = finding => [finding.PkgName,finding.InstalledVersion,finding.VulnerabilityID].join('|');
const parentBytes = readFileSync(new URL('proofs/c69-postgres/publication/vulnerabilities.adjudications.json',root));
assert.equal(hash(parentBytes),PARENT_RECEIPT);
const parentReceipt = JSON.parse(parentBytes).postgres;
export const C71_REVIEW_UNTIL = POSTGRES_REVIEW_RENEWAL_UNTIL;
verifyRenewedDecisions(parentReceipt.decisions);
const priorKeys = new Map(parentReceipt.decisions.map(d=>[[d.package,d.version,d.cve].join('|'),d]));
assert.ok(priorKeys.size>0 && [...priorKeys.values()].every(d=>!GLIBC.includes(d.package)),'postgres_c71_inherited_scope');
const packageRecords = text => new Map(text.trimEnd().split('\n\n').filter(Boolean).map((record,index)=>[
  /^Package: (.+)$/m.exec(record)?.[1] || '__other_' + index,record]));
const conffileBlock = record => /^Conffiles:\n(?: .+\n?)+/m.exec(record)?.[0].trimEnd() || null;

async function verifiedParent() {
  const bytes = await readFile(new URL('proofs/c69-postgres/publication/vulnerabilities.runtime-c69.json.gz',root));
  assert.equal(hash(bytes),PARENT_RUNTIME);
  const raw = await readFile(new URL('proofs/c69-postgres/publication/vulnerabilities.json',root));
  assert.equal(hash(raw),PARENT_REPORT);
  const report = JSON.parse(raw), runtime = JSON.parse(gunzipSync(bytes));
  assert.equal(report.Metadata.ImageID,C71_PARENT_CONFIG);
  assert.equal(report.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision'],PARENT_REVISION);
  // The C69 runtime is verified again against its own C58 parent; the lapsed C69 QUIC review is not reused.
  await verifyRenewedActiveImage();
  const changed = await withPostgresReviewRenewal(()=>validateC69Runtime(runtime,report,PARENT_REVISION));
  assert.deepEqual([parentReceipt.schema,parentReceipt.status,parentReceipt.runtimeProofSha256,parentReceipt.rawReportSha256,
    parentReceipt.immutableImageId],['otziv-postgres-c69-adjudication-v1','EXACT_RUNTIME_VERIFIED',PARENT_RUNTIME,PARENT_REPORT,
    runtime.candidate.reference]);
  assert.deepEqual(parentReceipt.changedFiles,changed);
  return runtime.candidate;
}

export async function validateC71Runtime(runtime, report, revision) {
  const before = await verifiedParent(), after = runtime.candidate;
  const packageBytes = await readFile(new URL('c71-postgres-glibc-delta.json',root));
  assert.equal(hash(packageBytes),PACKAGES);
  const packages = JSON.parse(packageBytes);
  verifyRenewedRuntime(after);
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
    'com.otziv.security.proof':C71_LABEL,'otziv.glibc':VERSION};
  assert.deepEqual({...after.configuration,User:after.configuration.User || ''},
    {...configuration,User:configuration.User || ''},'postgres_c71_configuration_changed');
  for (const [field,value] of Object.entries(after.configuration))
    assert.deepEqual(report.Metadata.ImageConfig.config[field] || null,value || null);
  for (const image of [before,after]) for (const [path,text] of Object.entries(image.captured))
    assert.equal(image.inventory[path]?.sha256,hash(text),'postgres_c71_captured_metadata');
  const old = packageRecords(before.captured[STATUS]), next = packageRecords(after.captured[STATUS]);
  for (const name of GLIBC) {
    assert.ok(old.has(name) && next.has(name));
    assert.ok(old.get(name).split('\n').includes('Version: '+PREVIOUS));
    assert.ok(next.get(name).split('\n').includes('Version: '+VERSION));
    assert.match(next.get(name),/^Status: install ok installed$/m);
    assert.equal(conffileBlock(old.get(name)),conffileBlock(next.get(name)));
    old.delete(name); next.delete(name);
  }
  assert.deepEqual(next,old,'postgres_c71_unrelated_package_changed');
  const changed = [...new Set([...Object.keys(before.inventory),...Object.keys(after.inventory)])]
    .filter(path=>!isDeepStrictEqual(before.inventory[path],after.inventory[path]));
  assert.deepEqual(changed.sort(),Object.keys(packages).sort(),'postgres_c71_package_file_set');
  for(const file of changed) assert.deepEqual(after.inventory[file],packages[file],'postgres_c71_package_bytes:'+file);
  assert.ok(changed.includes('usr/lib/x86_64-linux-gnu/libc.so.6'));
  assert.deepEqual(Object.keys(runtime.elfImports).sort(),['usr/local/pgsql/bin/postgres','usr/local/pgsql/lib/libpq.so.5.17']);
  for (const [path,proof] of Object.entries(runtime.elfImports)) {
    assert.equal(proof.sha256,after.inventory[path].sha256);
    assert.equal(proof.sha256,before.inventory[path].sha256);
    const symbols = proof.undefinedDynamicSymbols;
    assert.deepEqual(symbols,[...new Set(symbols)].sort());
    assert.ok(symbols.includes('TLS_method') && symbols.includes('SSL_CTX_new'));
    assert.ok(!symbols.some(s=>/QUIC|quic/.test(s)),'postgres_c71_quic_surface_changed');
  }
  assert.deepEqual(after.configuration.ExposedPorts,{'5432/tcp':{}});
  assert.deepEqual(after.configuration.Cmd,['postgres']);
  return changed.sort();
}

export const c71ReviewOpen = postgresReviewRenewalOpen;

export async function c71Receipt(report, bytes, id, runtimeBytes, revision) {
  const runtime = JSON.parse(gunzipSync(runtimeBytes));
  assert.equal(runtime.candidate.reference,id);
  const changedFiles = await validateC71Runtime(runtime,report,revision);
  assert.ok(c71ReviewOpen(),'postgres_c71_inherited_review_expired');
  const decisions=[];
  for (const [resultIndex,section] of report.Results.entries()) for (const [findingIndex,f] of (section.Vulnerabilities||[]).entries()) {
    const parent = priorKeys.get(key(f));
    if (parent && section.Class==='os-pkgs' && section.Type==='debian' && f.DataSource?.ID==='debian'
        && ['HIGH','CRITICAL'].includes(f.Severity) && Boolean(f.FixedVersion)===parent.fixedHighOrCritical)
      decisions.push({...parent,resultIndex,findingIndex,sourceReceiptSha256:PARENT_RECEIPT,originReceiptSha256:ORIGIN_RECEIPT});
  }
  return {schema:'otziv-postgres-c71-adjudication-v1',status:'EXACT_RUNTIME_VERIFIED',rawReportModified:false,
    rawReportSha256:hash(bytes),imageConfigId:report.Metadata.ImageID,immutableImageId:id,runtimeProofSha256:hash(runtimeBytes),
    parentRuntimeSha256:PARENT_RUNTIME,parentReceiptSha256:PARENT_RECEIPT,packageInventorySha256:PACKAGES,
    validUntil:C71_REVIEW_UNTIL,changedFiles,decisions};
}

export async function adjudicateC71(report,bytes,id,scratch) {
  const output=join(scratch,'postgres-runtime-c71.json.gz');
  try {
    await run(process.platform==='win32'?'python':'python3',['-B',fileURLToPath(new URL('postgres-c69-inspection.py',root)),
      '--candidate',id,'--output',output,'--temporary-directory',scratch],{timeoutMs:600000});
    return await c71Receipt(report,bytes,id,await readFile(output),report.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision']);
  } catch (error) { return {schema:'otziv-postgres-c71-adjudication-v1',status:'REJECTED',decisions:[],reason:String(error.message).split('\n')[0].slice(0,180)}; }
}

export function effectiveC71Summary(summary,receipt) {
  if (receipt.status!=='EXACT_RUNTIME_VERIFIED') return {...summary,result:'FAIL'};
  assert.equal(receipt.parentRuntimeSha256,PARENT_RUNTIME);
  assert.equal(receipt.parentReceiptSha256,PARENT_RECEIPT);
  assert.equal(receipt.packageInventorySha256,PACKAGES);
  assert.equal(receipt.validUntil,C71_REVIEW_UNTIL);
  assert.ok(c71ReviewOpen(),'postgres_c71_inherited_review_expired');
  verifyRenewedDecisions(receipt.decisions);
  let fixed=summary.blockingFixedHighOrCritical, unfixed=summary.unfixedHighOrCritical;
  for (const d of receipt.decisions) {
    assert.deepEqual([d.sourceReceiptSha256,d.originReceiptSha256],[PARENT_RECEIPT,ORIGIN_RECEIPT]);
    assert.ok(!GLIBC.includes(d.package),'postgres_c71_glibc_never_inherited');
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
