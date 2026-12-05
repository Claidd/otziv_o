import test from 'node:test';
import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import {gunzipSync} from 'node:zlib';
import {validateC69Runtime,c69Receipt,effectiveC69Summary,c69ReviewOpen,C69_REVIEW_UNTIL,C69_LABEL} from './postgres-c69-adjudication.mjs';
import {combinedScanSummary} from './scan-verdict.mjs';
import {summarizeReport} from './scan.mjs';
import {enterPostgresReviewRenewal} from './postgres-review-renewal.mjs';

// Historical PostgreSQL proofs replay as of the review renewal of 2026-12-05.
enterPostgresReviewRenewal();

// Local stopped-image fixtures are tests, never publication or deployment evidence.
const runtimeBytes=await readFile(new URL('fixtures/c69-postgres-candidate.runtime.json.gz',import.meta.url));
const rawBytes=gunzipSync(await readFile(new URL('fixtures/c69-postgres-candidate.scan.json.gz',import.meta.url)));
const runtime=JSON.parse(gunzipSync(runtimeBytes)),raw=JSON.parse(rawBytes);
const revision=raw.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision'];
const receipt=await c69Receipt(raw,rawBytes,runtime.candidate.reference,runtimeBytes,revision);
const summary=summarizeReport(raw);
const findings=report=>report.Results.flatMap(r=>r.Vulnerabilities||[]);

test('actual official OpenSSL overlay preserves PostgreSQL, gosu, configuration and unrelated files',async()=>{
  assert.equal(raw.Metadata.ImageConfig.config.Labels['com.otziv.security.proof'],C69_LABEL);
  const changed=await validateC69Runtime(runtime,raw,revision);
  for (const path of ['usr/bin/openssl','usr/lib/x86_64-linux-gnu/libssl.so.3','usr/lib/x86_64-linux-gnu/libcrypto.so.3',
    'usr/lib/x86_64-linux-gnu/ossl-modules/legacy.so','var/lib/dpkg/status']) assert.ok(changed.includes(path),path);
  assert.ok(!changed.includes('etc/ssl/openssl.cnf'));
  assert.ok(!changed.some(path=>path.startsWith('usr/local/pgsql/') || path==='usr/local/bin/gosu'));
  const result=effectiveC69Summary(summary,receipt);
  assert.equal(result.result,'PASS');
  assert.equal(result.effectiveBlockingFixedHighOrCritical,0);
  assert.equal(result.effectiveUnfixedHighOrCritical,0);
  assert.equal(result.high+result.critical,summary.high+summary.critical);
  assert.deepEqual(combinedScanSummary(summary,{postgres:receipt}).result,'PASS');
  // Only the decisions C64 inherited from C58 carry over; no OpenSSL package is ever adjudicated.
  assert.ok(receipt.decisions.length>0);
  assert.ok(receipt.decisions.every(d=>!['libssl3t64','openssl','openssl-provider-legacy'].includes(d.package)));
  assert.ok(!receipt.decisions.some(d=>d.state==='quic_not_used_by_unchanged_postgres_entrypoint'));
  assert.ok(!findings(raw).some(f=>['libssl3t64','openssl','openssl-provider-legacy'].includes(f.PkgName)
    && ['HIGH','CRITICAL'].includes(f.Severity)));
});

test('unrelated binary, conffile, package or launch changes reject the candidate',async()=>{
  const binary=structuredClone(runtime);
  binary.candidate.inventory['usr/local/pgsql/bin/postgres'].sha256='a'.repeat(64);
  await assert.rejects(validateC69Runtime(binary,raw,revision));
  const conffile=structuredClone(runtime);
  conffile.candidate.inventory['etc/ssl/openssl.cnf'].sha256='b'.repeat(64);
  await assert.rejects(validateC69Runtime(conffile,raw,revision));
  const quic=structuredClone(runtime);
  quic.elfImports['usr/local/pgsql/bin/postgres'].undefinedDynamicSymbols.push('OSSL_QUIC_server_method');
  quic.elfImports['usr/local/pgsql/bin/postgres'].undefinedDynamicSymbols.sort();
  await assert.rejects(validateC69Runtime(quic,raw,revision));
  const command=structuredClone(runtime);
  command.candidate.configuration.Cmd=['openssl','s_server','-quic'];
  await assert.rejects(validateC69Runtime(command,raw,revision));
  const unrelated=structuredClone(runtime);
  const status=unrelated.candidate.captured['var/lib/dpkg/status'];
  unrelated.candidate.captured['var/lib/dpkg/status']=status.replace(/^(Package: libzstd1\n(?:.+\n)*?Version: ).+$/m,'$1'+'9.9.9');
  await assert.rejects(validateC69Runtime(unrelated,raw,revision));
});

test('any OpenSSL finding of the candidate stays blocking, fixed or not',async()=>{
  for (const fixedVersion of [undefined,'3.5.11-1~deb13u1']) {
    const changed=structuredClone(raw);
    const section=changed.Results.find(r=>r.Class==='os-pkgs' && r.Type==='debian');
    section.Vulnerabilities=[...(section.Vulnerabilities||[]),{VulnerabilityID:'CVE-2026-107494',PkgName:'libssl3t64',
      InstalledVersion:'3.5.10-1~deb13u1',Severity:'HIGH',DataSource:{ID:'debian'},
      ...(fixedVersion?{FixedVersion:fixedVersion,Status:'fixed'}:{Status:'affected'})}];
    const bytes=Buffer.from(JSON.stringify(changed));
    const next=await c69Receipt(changed,bytes,runtime.candidate.reference,runtimeBytes,revision);
    assert.ok(!next.decisions.some(d=>d.package==='libssl3t64'));
    assert.equal(effectiveC69Summary(summarizeReport(changed),next).result,'FAIL');
  }
});

test('another fixed or unfixed finding remains blocking and decisions cannot be altered',()=>{
  for(const counter of ['blockingFixedHighOrCritical','unfixedHighOrCritical'])
    assert.equal(effectiveC69Summary({...summary,high:summary.high+1,[counter]:summary[counter]+1},receipt).result,'FAIL');
  const flipped=structuredClone(receipt);
  flipped.decisions[0].fixedHighOrCritical=!flipped.decisions[0].fixedHighOrCritical;
  assert.throws(()=>effectiveC69Summary(summary,flipped));
  const foreign=structuredClone(receipt);
  foreign.decisions[0].package='openssl';
  assert.throws(()=>effectiveC69Summary(summary,foreign));
  assert.equal(effectiveC69Summary(summary,{...receipt,status:'REJECTED'}).result,'FAIL');
});

test('the inherited review lapses with its source on 1 January 2027',()=>{
  assert.equal(receipt.validUntil,'2027-01-01T00:00:00Z');
  assert.equal(C69_REVIEW_UNTIL,'2027-01-01T00:00:00Z');
  assert.ok(c69ReviewOpen(new Date('2026-12-31T23:59:59.999Z')));
  assert.ok(!c69ReviewOpen(new Date('2027-01-01T00:00:00Z')));
});
