// Owner's extension of 2026-12-03 for the C64 OpenSSL QUIC review. postgres-c64-adjudication.mjs is
// an executed source bound byte for byte by the C64 acceptance, so it stays unchanged; the functions
// below are its c64Receipt, adjudicateC64 and effectiveC64Summary verbatim except for the deadline.
// Debian postponed both QUIC fixes for trixie ("Fix along with future update"). The published receipt
// keeps validUntil 2026-12-02; the review now holds through 31 January 2027 (UTC). A Debian fix still
// ends it earlier: a QUIC finding with a fixed version is never matched, so the scan fails.
import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import {readFileSync} from 'node:fs';
import {gunzipSync} from 'node:zlib';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import {run} from '../recovery/process.mjs';
import {hash} from './postgres-c51-adjudication.mjs';
import {validateC64Runtime, C64_LABEL, C64_PARENT, C64_PARENT_CONFIG} from './postgres-c64-adjudication.mjs';

export {C64_LABEL, C64_PARENT, C64_PARENT_CONFIG, validateC64Runtime};
export const QUIC_REVIEW_EXTENDED_UNTIL = '2027-02-01T00:00:00Z';
export const quicReviewOpen = (now = new Date()) => now < new Date(QUIC_REVIEW_EXTENDED_UNTIL);

const root = new URL('./',import.meta.url);
const PARENT_RUNTIME = 'e40356f7e18e9220cf1e6495e0af78116ce89aa27d74d9ccd1b191a86d638252';
const PARENT_RECEIPT = '7f60e10cfc9ea6a48e7f0672e2755760909b0cacaebc3e8747b2182eeff19d1c';
const PACKAGES = '79defb04af18aceecf6a2360969f70b2c140bdeeef05857ec35ebda4aa44cbe5';
const QUIC_CVES = new Set(['CVE-2026-107494','CVE-2026-124709']);
const SSL_PACKAGES = new Set(['libssl3t64','openssl','openssl-provider-legacy']);
const REVIEW_UNTIL = '2026-12-02T00:00:00Z';
const PG_PROTOCOL = 'https://www.postgresql.org/docs/17/protocol.html';
const advisory = cve => 'https://openssl-library.org/news/secadv/' + (cve==='CVE-2026-107494'?'20261124':'20261117') + '.txt';
const key = finding => [finding.PkgName,finding.InstalledVersion,finding.VulnerabilityID].join('|');
const priorBytes = readFileSync(new URL('proofs/c58-postgres/publication/vulnerabilities.adjudications.json',root));
assert.equal(hash(priorBytes),PARENT_RECEIPT);
const priorKeys = new Map(JSON.parse(priorBytes).postgres.decisions.map(d=>[[d.package,d.version,d.cve].join('|'),d]));

export async function c64Receipt(report, bytes, id, runtimeBytes, revision) {
  const runtime = JSON.parse(gunzipSync(runtimeBytes));
  assert.equal(runtime.candidate.reference,id);
  const changedFiles = await validateC64Runtime(runtime,report,revision);
  assert.ok(quicReviewOpen(),'postgres_c64_quic_review_expired');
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
  assert.ok(quicReviewOpen(),'postgres_c64_quic_review_expired');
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
