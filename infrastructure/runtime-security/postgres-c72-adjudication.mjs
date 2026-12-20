import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import {readFileSync} from 'node:fs';
import {isDeepStrictEqual} from 'node:util';
import {gunzipSync} from 'node:zlib';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import {run} from '../recovery/process.mjs';
import {hash} from './postgres-c51-adjudication.mjs';
import {validateC71Runtime} from './postgres-c71-adjudication.mjs';
import {verifyRenewedRuntime, verifyRenewedDecisions,
  postgresReviewRenewalOpen, POSTGRES_REVIEW_RENEWAL_UNTIL} from './postgres-review-renewal.mjs';

// C72 changes only the executable used to drop privileges. Inspect stopped images
// and revalidate the exact C71 filesystem before carrying over any prior findings.
export const C72_LABEL = 'postgres-c72-gosu-go1275';
export const C72_PARENT = 'ghcr.io/claidd/otziv-security@sha256:c1529c5114b4cee03950f92b764b1be7d938eac4cc3db23b6ac9cee08eda42fb';
export const C72_PARENT_CONFIG = 'sha256:0f4abbef5ab47e58cff3cbe9a2ddfe27fbd7f1a89e5b29edb04e2d8523dcfdbf';
const root = new URL('./',import.meta.url);
const PARENT_RUNTIME = '08f8a5f9b3e3f38169c6c6873c674335b06f181edf013a6f1ea7ee5ae72d88ec';
const PARENT_REPORT = '57eae9e24a873c6b5af0a117afa17cf9e2d94911cbfeff0b177e06a3004fb7db';
const PARENT_RECEIPT = 'd42e78899afe2a63c12aef519a03b726ab06c0b663084a1be57012c2c8ad6141';
const PARENT_REVISION = '51dc6b5f38fb9bf2cd95558b0ffb4baa645eb5ea';
const parentBytes = readFileSync(new URL('proofs/c71-postgres/publication/vulnerabilities.adjudications.json',root));
assert.equal(hash(parentBytes),PARENT_RECEIPT);
const parentReceipt = JSON.parse(parentBytes).postgres;
verifyRenewedDecisions(parentReceipt.decisions);
const key = finding => [finding.PkgName,finding.InstalledVersion,finding.VulnerabilityID].join('|');
const priorKeys = new Map(parentReceipt.decisions.map(d=>[[d.package,d.version,d.cve].join('|'),d]));
export const C72_REVIEW_UNTIL = POSTGRES_REVIEW_RENEWAL_UNTIL;
export const c72ReviewOpen = postgresReviewRenewalOpen;

async function verifiedParent() {
  const bytes = await readFile(new URL('proofs/c71-postgres/publication/vulnerabilities.runtime-c71.json.gz',root));
  assert.equal(hash(bytes),PARENT_RUNTIME);
  const raw = await readFile(new URL('proofs/c71-postgres/publication/vulnerabilities.json',root));
  assert.equal(hash(raw),PARENT_REPORT);
  const report = JSON.parse(raw), runtime = JSON.parse(gunzipSync(bytes));
  assert.equal(report.Metadata.ImageID,C72_PARENT_CONFIG);
  assert.equal(report.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision'],PARENT_REVISION);
  const changed = await validateC71Runtime(runtime,report,PARENT_REVISION);
  assert.deepEqual([parentReceipt.schema,parentReceipt.status,parentReceipt.runtimeProofSha256,parentReceipt.rawReportSha256,
    parentReceipt.immutableImageId],['otziv-postgres-c71-adjudication-v1','EXACT_RUNTIME_VERIFIED',PARENT_RUNTIME,PARENT_REPORT,
    runtime.candidate.reference]);
  assert.deepEqual(parentReceipt.changedFiles,changed);
  return runtime;
}

// https://security-tracker.debian.org/tracker/CVE-2026-137717
// https://www.cve.org/CVERecord?id=CVE-2026-137717
// The affected implementation is the MIT KDC, not the four client shared objects.
// Require the exact, audited client-only filesystem and original Debian package records.
const KDC = 'CVE-2026-137717';
const libraryDirectory = 'usr/lib/x86_64-linux-gnu/';
const clients = new Map([
  ['libgssapi-krb5-2', libraryDirectory + 'libgssapi_krb5.so.2.2'],
  ['libk5crypto3', libraryDirectory + 'libk5crypto.so.3.1'],
  ['libkrb5-3', libraryDirectory + 'libkrb5.so.3.3'],
  ['libkrb5support0', libraryDirectory + 'libkrb5support.so.0.1']
]);

export function checkClientOnly(image) {
  const status = image.captured['var/lib/dpkg/status'];
  assert.doesNotMatch(status,/^Package: (krb5-kdc(?:-ldap)?|krb5-admin-server|libkdb5-\S+)$/m);
  for (const path of Object.keys(image.inventory))
    assert.doesNotMatch(path,/(?:^|\/)(?:krb5kdc|kadmind|kdb5_util|libkdb5[^/]*|kdc)(?:$|[./])/i,'postgres_c72_kdc_present');
  for (const [name,file] of clients) {
    assert.ok(status.split('\n\n').some(block=>block.startsWith('Package: '+name+'\n')
      && block.split('\n').includes('Version: 1.22.3+otziv1')), 'postgres_c72_client_status');
    assert.equal(image.inventory[file]?.kind,'file','postgres_c72_client_missing');
  }
}

export async function validateC72Runtime(runtime, report, revision) {
  const previous = await verifiedParent(), before = previous.candidate, after = runtime.candidate;
  verifyRenewedRuntime(after);
  checkClientOnly(after);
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
    'com.otziv.security.proof':C72_LABEL,'com.otziv.gosu.go':'1.27.5'};
  assert.deepEqual({...after.configuration,User:after.configuration.User || ''},
    {...configuration,User:configuration.User || ''},'postgres_c72_configuration_changed');
  for (const [field,value] of Object.entries(after.configuration))
    assert.deepEqual(report.Metadata.ImageConfig.config[field] || null,value || null);
  for (const image of [before,after]) for (const [path,text] of Object.entries(image.captured))
    assert.equal(image.inventory[path]?.sha256,hash(text),'postgres_c72_captured_metadata');
  assert.deepEqual(runtime.elfImports,previous.elfImports,'postgres_c72_postgres_imports');
  assert.deepEqual(after.captured,before.captured,'postgres_c72_package_records_changed');
  const changed = [...new Set([...Object.keys(before.inventory),...Object.keys(after.inventory)])]
    .filter(path=>!isDeepStrictEqual(before.inventory[path],after.inventory[path]));
  assert.deepEqual(changed,['usr/local/bin/gosu'],'postgres_c72_unrelated_files_changed');
  const binary = after.inventory['usr/local/bin/gosu'];
  assert.deepEqual([binary.kind,binary.mode,binary.uid,binary.gid],['file',0o755,0,0]);
  // Independent, reproducible linux/amd64 build of the checksum-pinned gosu source.
  assert.equal(binary.sha256,'2d29b4260b05c44c169c80daa432abc93a787f40d0d1b878db27303cb11d4bac');
  assert.notEqual(binary.sha256,before.inventory['usr/local/bin/gosu'].sha256);
  const info = runtime.gosuBuildInfo;
  assert.match(info,/^\/tmp\/gosu: go1\.27\.5\r?$/m,'postgres_c72_go_version');
  for (const [key,value] of [['CGO_ENABLED','0'],['GOOS','linux'],['GOARCH','amd64'],['-trimpath','true']])
    assert.ok(info.split('\n').some(line=>line.trim()==='build\t'+key+'='+value),'postgres_c72_go_build:'+key);
  assert.match(info,/^\s*path\s+github\.com\/tianon\/gosu\r?$/m);
  const scanned = report.Results.filter(result=>result.Class==='lang-pkgs' && result.Type==='gobinary');
  assert.equal(scanned.length,1,'postgres_c72_go_coverage');
  assert.match(scanned[0].Target,/(?:^|\/)usr\/local\/bin\/gosu$/);
  const stdlib = scanned[0].Packages.filter(pkg=>pkg.Name==='stdlib');
  assert.equal(stdlib.length,1);
  assert.equal(stdlib[0].Version,'v1.27.5','postgres_c72_scanned_go_version');
  return changed;
}

export function reviewC72Findings(report) {
  const decisions=[];
  for (const [resultIndex,section] of report.Results.entries()) for (const [findingIndex,f] of (section.Vulnerabilities||[]).entries()) {
    if (section.Class!=='os-pkgs' || section.Type!=='debian' || f.DataSource?.ID!=='debian'
        || !['HIGH','CRITICAL'].includes(f.Severity) || f.FixedVersion) continue;
    const prior=priorKeys.get(key(f));
    if (prior) decisions.push({...prior,resultIndex,findingIndex,sourceReceiptSha256:PARENT_RECEIPT});
    if (f.VulnerabilityID===KDC && clients.has(f.PkgName) && f.InstalledVersion==='1.22.3+otziv1' && f.Severity==='HIGH')
      decisions.push({resultIndex,findingIndex,cve:KDC,package:f.PkgName,version:f.InstalledVersion,
        state:'not_affected',justification:'vulnerable_implementation_absent',fixedHighOrCritical:false,unfixedHighOrCritical:true});
  }
  return decisions;
}

export async function c72Receipt(report,bytes,id,runtimeBytes,revision) {
  const runtime = JSON.parse(gunzipSync(runtimeBytes));
  assert.equal(runtime.candidate.reference,id);
  const changedFiles = await validateC72Runtime(runtime,report,revision);
  assert.ok(c72ReviewOpen(),'postgres_c72_inherited_review_expired');
  return {schema:'otziv-postgres-c72-adjudication-v1',status:'EXACT_RUNTIME_VERIFIED',rawReportModified:false,
    rawReportSha256:hash(bytes),imageConfigId:report.Metadata.ImageID,immutableImageId:id,runtimeProofSha256:hash(runtimeBytes),
    parentRuntimeSha256:PARENT_RUNTIME,parentReceiptSha256:PARENT_RECEIPT,validUntil:C72_REVIEW_UNTIL,changedFiles,
    decisions:reviewC72Findings(report)};
}

export async function adjudicateC72(report,bytes,id,scratch) {
  const output=join(scratch,'postgres-runtime-c72.json.gz');
  try {
    await run(process.platform==='win32'?'python':'python3',['-B',fileURLToPath(new URL('postgres-c69-inspection.py',root)),
      '--candidate',id,'--output',output,'--temporary-directory',scratch],{timeoutMs:600000});
    return await c72Receipt(report,bytes,id,await readFile(output),report.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision']);
  } catch (error) { return {schema:'otziv-postgres-c72-adjudication-v1',status:'REJECTED',decisions:[],reason:String(error.message).split('\n')[0].slice(0,180)}; }
}

export function effectiveC72Summary(summary,receipt) {
  if (receipt.status!=='EXACT_RUNTIME_VERIFIED') return {...summary,result:'FAIL'};
  assert.equal(receipt.parentRuntimeSha256,PARENT_RUNTIME);
  assert.equal(receipt.parentReceiptSha256,PARENT_RECEIPT);
  assert.equal(receipt.validUntil,C72_REVIEW_UNTIL);
  assert.ok(c72ReviewOpen(),'postgres_c72_inherited_review_expired');
  assert.deepEqual(receipt.changedFiles,['usr/local/bin/gosu']);
  const seen = new Set();
  verifyRenewedDecisions(receipt.decisions.filter(d=>d.cve!==KDC));
  for (const d of receipt.decisions) {
    const id=[d.package,d.version,d.cve].join('|');
    assert.ok(!seen.has(id),'postgres_c72_duplicate_decision');
    seen.add(id);
    if (d.cve===KDC) {
      assert.ok(clients.has(d.package) && d.version==='1.22.3+otziv1');
      assert.deepEqual([d.state,d.justification,d.fixedHighOrCritical,d.unfixedHighOrCritical],
        ['not_affected','vulnerable_implementation_absent',false,true]);
    } else {
      assert.equal(d.sourceReceiptSha256,PARENT_RECEIPT);
      assert.ok(priorKeys.has(id));
    }
  }
  const fixed=summary.blockingFixedHighOrCritical, unfixed=summary.unfixedHighOrCritical-seen.size;
  assert.ok(fixed>=0 && unfixed>=0);
  return {...summary,effectiveBlockingFixedHighOrCritical:fixed,effectiveUnfixedHighOrCritical:unfixed,
    adjudicatedPostgresFixedHighOrCritical:0,adjudicatedPostgresUnfixedHighOrCritical:seen.size,
    unresolvedRiskReview:unfixed?'REQUIRED':'NONE',result:fixed || unfixed?'FAIL':'PASS'};
}
