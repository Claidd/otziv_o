import test from 'node:test';
import assert from 'node:assert/strict';
import {execFile} from 'node:child_process';
import {createHash} from 'node:crypto';
import {readFile} from 'node:fs/promises';
import {fileURLToPath, pathToFileURL} from 'node:url';
import {promisify} from 'node:util';
import {gunzipSync} from 'node:zlib';
import {POSTGRES_REVIEW_RENEWED_AT, POSTGRES_REVIEW_RENEWAL_UNTIL, POSTGRES_REVIEW_RENEWAL_PATH, postgresReviewRenewalOpen,
  withPostgresReviewRenewal, verifyRenewedDecisions, verifyRenewedRuntime, verifyRenewedActiveImage, c69Receipt,
  effectiveC69Summary, C69_LABEL} from './postgres-review-renewal.mjs';
import {c69ReviewOpen, C69_REVIEW_UNTIL} from './postgres-c69-adjudication.mjs';
import {QUIC_REVIEW_EXTENDED_UNTIL} from './postgres-c64-quic-extension.mjs';
import {summarizeReport} from './scan.mjs';
import {combinedScanSummary} from './scan-verdict.mjs';

const root = new URL('./', import.meta.url);
const repository = new URL('../../', root);
const hash = bytes => createHash('sha256').update(bytes).digest('hex');
const run = promisify(execFile);
const publication = 'proofs/c69-postgres/publication/';
const receiptBytes = await readFile(new URL(publication + 'vulnerabilities.adjudications.json', root));
const runtimeBytes = await readFile(new URL(publication + 'vulnerabilities.runtime-c69.json.gz', root));
const rawBytes = await readFile(new URL(publication + 'vulnerabilities.json', root));
const published = JSON.parse(receiptBytes).postgres, raw = JSON.parse(rawBytes);
const runtime = JSON.parse(gunzipSync(runtimeBytes));
const renewal = JSON.parse(await readFile(new URL(POSTGRES_REVIEW_RENEWAL_PATH, repository)));

// A child process with a shifted wall clock shows what the renewed modules and any other reader see.
async function probe(at) {
  const {stdout} = await run(process.execPath, ['--import', pathToFileURL(fileURLToPath(new URL('fixtures/postgres-review-renewal-shift-clock.mjs', root))).href,
    fileURLToPath(new URL('fixtures/postgres-review-renewal-probe.mjs', root))], {env: {...process.env, SHIFT_CLOCK_TO: at}, timeout: 120000});
  return JSON.parse(stdout.trim().split('\n').at(-1));
}

test('the renewal re-reviews exactly the September reviews C69 inherits, while they were still in force', () => {
  assert.equal(POSTGRES_REVIEW_RENEWED_AT, '2026-12-05T11:15:00Z');
  assert.equal(POSTGRES_REVIEW_RENEWAL_UNTIL, '2027-04-01T00:00:00Z');
  assert.equal(C69_REVIEW_UNTIL, '2027-01-01T00:00:00Z');
  assert.equal(QUIC_REVIEW_EXTENDED_UNTIL, '2027-02-01T00:00:00Z');
  for (const item of renewal.renewedReviews) assert.ok(Date.parse(POSTGRES_REVIEW_RENEWED_AT) < Date.parse(item.validUntil), item.path);
  assert.deepEqual(renewal.decisions.map(item => [item.package, item.version, item.cve]).sort(),
    published.decisions.map(item => [item.package, item.version, item.cve]).sort());
  assert.ok(renewal.decisions.every(item => item.debianTrixie === 'no-dsa'));
});

test('the renewal window opens at the review and closes at validUntil, on the real clock', () => {
  assert.equal(postgresReviewRenewalOpen(), true);
  for (const [at, open] of [['2026-12-05T11:14:59.999Z', false], ['2026-12-05T11:15:00Z', true], ['2027-01-02T00:00:00Z', true],
    ['2027-03-31T23:59:59.999Z', true], ['2027-04-01T00:00:00Z', false], ['invalid', false]])
    assert.equal(postgresReviewRenewalOpen(new Date(at)), open, at);
  assert.throws(() => withPostgresReviewRenewal(() => 'ran', new Date('2027-04-01T00:00:00Z')), /postgres_review_renewal_expired/);
  assert.throws(() => withPostgresReviewRenewal(() => 'ran', new Date('2026-12-01T00:00:00Z')), /postgres_review_renewal_expired/);
  assert.equal(withPostgresReviewRenewal(() => 'ran'), 'ran');
});

test('inside the renewal only the renewed review modules read its instant; any other reader keeps the real time', async () => {
  const before = Date.now();
  const seen = withPostgresReviewRenewal(() => ({own: new Date().getTime(), now: Date.now(), open: c69ReviewOpen()}));
  assert.ok(seen.own >= before && seen.now >= before && seen.own > Date.parse(POSTGRES_REVIEW_RENEWED_AT));
  assert.equal(seen.open, true);
  assert.equal(new Date(0).toISOString(), '1970-01-01T00:00:00.000Z');
  assert.equal(Date.parse('2027-01-01T00:00:00Z'), Date.UTC(2027, 0, 1));
  assert.ok(new Date() instanceof Date && Date.name === 'Date' && typeof Date() === 'string');
  // A clock past the September expiry: the renewed modules replay as of the renewal, nothing else moves.
  const january = await probe('2027-01-02T12:00:00Z');
  assert.deepEqual([january.open, january.inside.c69, january.inside.quic, january.inside.c14], [true, true, true, '2027-01-01T00:00:00Z']);
  assert.match(january.inside.unrelated, /^2027-01-02T12:00:00/);
  assert.match(january.inside.unrelatedNow, /^2027-01-02T12:00:00/);
  assert.deepEqual([january.outside.c69, january.outside.quic, january.outside.c14], [false, true, 'error:postgres_review_expired']);
  // The owner's QUIC decision ends on 2027-02-01 outside the C69 lineage replay.
  const february = await probe('2027-02-02T12:00:00Z');
  assert.deepEqual([february.inside.c69, february.inside.quic, february.outside.quic], [true, true, false]);
  // After validUntil the renewal refuses, so every replay fails again without any change.
  const april = await probe('2027-04-01T00:00:01Z');
  assert.equal(april.open, false);
  assert.equal(april.inside, 'error:postgres_review_renewal_expired');
  assert.deepEqual([april.outside.c69, april.outside.c14], [false, 'error:postgres_review_expired']);
});

test('the published C69 receipt and runtime are the renewed image, decisions and absent implementations', async () => {
  const active = await verifyRenewedActiveImage();
  assert.deepEqual(active, {reference: renewal.activeImage.reference, imageConfigId: published.imageConfigId, decisions: 14});
  assert.equal(verifyRenewedDecisions(published.decisions), 14);
  verifyRenewedRuntime(runtime.candidate);
  const tampered = async path => path.endsWith('vulnerabilities.adjudications.json') ? Buffer.from(receiptBytes.toString().replace('"libuuid1"', '"libuuid2"'))
    : readFile(new URL(path, repository));
  await assert.rejects(verifyRenewedActiveImage(tampered), /postgres_review_renewal_receipt_changed/);
});

test('a decision the renewal did not re-review, a Debian fix or a changed reason is never subtracted', () => {
  const decision = published.decisions.find(item => item.cve === 'CVE-2026-78409');
  for (const [changed, reason] of [
    [{...decision, cve: 'CVE-2026-99999'}, /unknown_decision/], [{...decision, version: '2.41.5-0+deb13u2'}, /unknown_decision/],
    [{...decision, package: 'util-linux'}, /unknown_decision/], [{...decision, fixedHighOrCritical: true, unfixedHighOrCritical: false}, /decision_changed/],
    [{...decision, justification: 'fixed_upstream_source'}, /decision_changed/], [{...decision, state: 'affected'}, /decision_changed/]])
    assert.throws(() => verifyRenewedDecisions([changed]), reason);
  assert.throws(() => verifyRenewedDecisions([decision, decision]), /duplicate_decision/);
  assert.throws(() => verifyRenewedDecisions(undefined), /postgres_review_renewal_decisions/);
});

test('an affected implementation in the runtime or a missing inventoried library ends the renewal', () => {
  const inventory = runtime.candidate.inventory, file = inventory['usr/lib/x86_64-linux-gnu/libuuid.so.1.3.0'];
  for (const [path, name] of [['usr/bin/infocmp', 'infocmp'], ['usr/bin/tic', 'infocmp'], ['usr/lib/systemd/systemd-homed', 'systemd-homed'],
    ['usr/bin/mount', 'util-linux-mount'], ['usr/bin/nsenter', 'util-linux-mount'], ['usr/lib/x86_64-linux-gnu/libmount.so.1', 'util-linux-mount'],
    ['usr/lib/x86_64-linux-gnu/libxml2.so.2', 'libxml2-2.15.4-source'], ['usr/lib/python3/dist-packages/libxml2mod.so', 'libxml2-python-bindings']])
    assert.throws(() => verifyRenewedRuntime({inventory: {...inventory, [path]: file}}), new RegExp('implementation_present:' + name), path);
  for (const path of ['usr/lib/x86_64-linux-gnu/libsystemd.so.0.40.0', 'usr/lib/x86_64-linux-gnu/libtinfo.so.6.5',
    'usr/lib/x86_64-linux-gnu/libuuid.so.1.3.0', 'usr/local/lib/libxml2.so.16.1.4']) {
    const {[path]: removed, ...rest} = inventory;
    assert.ok(removed);
    assert.throws(() => verifyRenewedRuntime({inventory: rest}), /library_missing/, path);
  }
});

test('renewed C69 receipt and verdict keep the unchanged adjudication and stay fail closed', async () => {
  const revision = raw.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision'];
  assert.equal(raw.Metadata.ImageConfig.config.Labels['com.otziv.security.proof'], C69_LABEL);
  const receipt = await c69Receipt(raw, rawBytes, published.immutableImageId, runtimeBytes, revision);
  assert.deepEqual(receipt, published);
  const summary = summarizeReport(raw);
  const verdict = effectiveC69Summary(summary, receipt);
  assert.deepEqual([verdict.result, verdict.effectiveBlockingFixedHighOrCritical, verdict.effectiveUnfixedHighOrCritical], ['PASS', 0, 0]);
  assert.equal(combinedScanSummary(summary, {postgres: receipt}).result, 'PASS');
  assert.equal(effectiveC69Summary(summary, {...receipt, status: 'REJECTED'}).result, 'FAIL');
  assert.throws(() => effectiveC69Summary(summary, {...receipt, decisions: [...receipt.decisions,
    {...receipt.decisions[0], cve: 'CVE-2026-99998'}]}), /unknown_decision/);
  // A finding outside the renewal keeps blocking: drop one decision and the verdict fails.
  assert.equal(effectiveC69Summary(summary, {...receipt, decisions: receipt.decisions.slice(1)}).result, 'FAIL');
});
