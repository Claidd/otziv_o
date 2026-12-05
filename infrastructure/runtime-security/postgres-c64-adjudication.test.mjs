import test from 'node:test';
import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import {gunzipSync} from 'node:zlib';
import {validateC64Runtime,c64Receipt,effectiveC64Summary,quicReviewOpen,QUIC_REVIEW_EXTENDED_UNTIL} from './postgres-c64-quic-extension.mjs';
import {createHash} from 'node:crypto';
import {summarizeReport} from './scan.mjs';
import {enterPostgresReviewRenewal} from './postgres-review-renewal.mjs';

// Historical PostgreSQL proofs replay as of the review renewal of 2026-12-05.
enterPostgresReviewRenewal();

// Local stopped-image fixtures are tests, never publication or deployment evidence.
const runtimeBytes=await readFile(new URL('fixtures/c64-postgres-candidate.runtime.json.gz',import.meta.url));
const rawBytes=gunzipSync(await readFile(new URL('fixtures/c64-postgres-candidate.scan.json.gz',import.meta.url)));
const runtime=JSON.parse(gunzipSync(runtimeBytes)),raw=JSON.parse(rawBytes);
const revision=raw.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision'];
const receipt=await c64Receipt(raw,rawBytes,runtime.candidate.reference,runtimeBytes,revision);
const summary=summarizeReport(raw);

test('actual official zstd overlay preserves PostgreSQL, gosu, configuration and unrelated files',async()=>{
  assert.ok((await validateC64Runtime(runtime,raw,revision)).includes('usr/bin/zstd'));
  const result=effectiveC64Summary(summary,receipt);
  assert.equal(result.result,'PASS');
  assert.equal(result.effectiveBlockingFixedHighOrCritical,0);
  assert.equal(result.effectiveUnfixedHighOrCritical,0);
  assert.equal(result.high+result.critical,summary.high+summary.critical);
});

test('unrelated binary changes and an OpenSSL QUIC entry point reject the candidate',async()=>{
  const binary=structuredClone(runtime);
  binary.candidate.inventory['usr/local/pgsql/bin/postgres'].sha256='a'.repeat(64);
  await assert.rejects(validateC64Runtime(binary,raw,revision));
  const quic=structuredClone(runtime);
  quic.elfImports['usr/local/pgsql/bin/postgres'].undefinedDynamicSymbols.push('OSSL_QUIC_server_method');
  quic.elfImports['usr/local/pgsql/bin/postgres'].undefinedDynamicSymbols.sort();
  await assert.rejects(validateC64Runtime(quic,raw,revision));
  const command=structuredClone(runtime);
  command.candidate.configuration.Cmd=['openssl','s_server','-quic'];
  await assert.rejects(validateC64Runtime(command,raw,revision));
});

test('another fixed or unfixed finding remains blocking, and QUIC review cannot hide a fixed finding',()=>{
  for(const counter of ['blockingFixedHighOrCritical','unfixedHighOrCritical'])
    assert.equal(effectiveC64Summary({...summary,high:summary.high+1,[counter]:summary[counter]+1},receipt).result,'FAIL');
  const changed=structuredClone(receipt);
  const d=changed.decisions.find(d=>d.state==='quic_not_used_by_unchanged_postgres_entrypoint');
  assert.ok(d);
  d.fixedHighOrCritical=true; d.unfixedHighOrCritical=false;
  assert.throws(()=>effectiveC64Summary(summary,changed));
});

test('the owner extension keeps the original receipt window and ends after 31 January 2027',async()=>{
  assert.equal(receipt.validUntil,'2026-12-02T00:00:00Z');
  assert.equal(QUIC_REVIEW_EXTENDED_UNTIL,'2027-02-01T00:00:00Z');
  assert.ok(quicReviewOpen(new Date('2026-12-03T00:00:00Z')));
  assert.ok(quicReviewOpen(new Date('2027-01-31T23:59:59.999Z')));
  assert.ok(!quicReviewOpen(new Date('2027-02-01T00:00:00Z')));
  // The reviewed module itself stays the bytes the C64 acceptance executed.
  const accepted=JSON.parse(await readFile(new URL('proofs/c64-postgres/acceptance.json',import.meta.url),'utf8'));
  const bound=accepted.executedSources['infrastructure/runtime-security/postgres-c64-adjudication.mjs'];
  const actual=createHash('sha256').update(await readFile(new URL('postgres-c64-adjudication.mjs',import.meta.url))).digest('hex');
  assert.equal(actual,bound);
});

test('a Debian fix for a QUIC CVE is never covered by the extended review',async()=>{
  const fixed=structuredClone(raw);
  const finding=fixed.Results.flatMap(r=>r.Vulnerabilities||[]).find(f=>f.VulnerabilityID==='CVE-2026-107494');
  assert.ok(finding);
  finding.FixedVersion='3.5.9-1~deb13u2';
  const bytes=Buffer.from(JSON.stringify(fixed));
  const changed=await c64Receipt(fixed,bytes,runtime.candidate.reference,runtimeBytes,revision);
  assert.ok(!changed.decisions.some(d=>d.cve==='CVE-2026-107494'&&d.package===finding.PkgName));
  assert.equal(effectiveC64Summary(summarizeReport(fixed),changed).result,'FAIL');
});
