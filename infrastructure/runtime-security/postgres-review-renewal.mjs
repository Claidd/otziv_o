// Renewal of 2026-12-05 for the September 2026 PostgreSQL reviews that the active C69 image inherits.
// The reviews, receipts and executed modules of C14, C15, C16, the September libxml2 review, C58, C64 and
// C69 are bound byte for byte by published acceptances and stay unchanged. Their own expiry checks read
// the wall clock. Inside withPostgresReviewRenewal exactly those listed modules read the renewal instant
// instead, so their unchanged derivations replay as of reviewedAt; every other clock reader, and every
// reader outside the scope, keeps the real time. Whether the reviews still hold is decided here against
// the real time: after validUntil the scope refuses to open and the gate fails again without any change.
import assert from 'node:assert/strict';
import {AsyncLocalStorage} from 'node:async_hooks';
import {createHash} from 'node:crypto';
import {readFileSync} from 'node:fs';
import {readFile} from 'node:fs/promises';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import {gunzipSync} from 'node:zlib';
import {run} from '../recovery/process.mjs';
import {c69Receipt as replayedC69Receipt, effectiveC69Summary as replayedC69Summary, C69_LABEL,
  C69_REVIEW_UNTIL} from './postgres-c69-adjudication.mjs';
import {QUIC_REVIEW_EXTENDED_UNTIL} from './postgres-c64-quic-extension.mjs';

export {C69_LABEL};
const root = new URL('./', import.meta.url);
const directory = new URL('adjudications/postgres-review-renewal-2026-12/', root);
export const POSTGRES_REVIEW_RENEWAL_PATH = 'infrastructure/runtime-security/adjudications/postgres-review-renewal-2026-12/renewal.json';
const RENEWAL_SHA256 = '13f307c95db914d61f8297ef2add359a4132d887014ea592f84647a83ddb5e0b';
const hash = bytes => createHash('sha256').update(bytes).digest('hex');
const key = item => [item.package, item.version, item.cve].join('|');
// The only modules whose clock reads the renewal replaces: the expiry checks of the renewed reviews.
const READER_MODULES = ['postgres-c14-adjudication.mjs', 'postgres-c15-adjudication.mjs', 'postgres-c16-adjudication.mjs',
  'postgres-c17-adjudication.mjs', 'postgres-libxml-september-review.mjs', 'postgres-c69-adjudication.mjs',
  'postgres-c64-quic-extension.mjs'];
const READERS = new Set(READER_MODULES.map(name => new URL(name, root).href));
const REVIEWS = ['proofs/c14-postgres/review.json', 'proofs/c15-postgres-libxml/review.json', 'proofs/c16-postgres/review.json',
  'proofs/c17-postgres-libxml/review.json', 'proofs/c58-postgres/publication/vulnerabilities.adjudications.json'];

const CLOCK = Symbol.for('otziv.postgres-review-renewal.clock');
function installClock() {
  if (globalThis[CLOCK]) return globalThis[CLOCK];
  const RealDate = globalThis.Date, scope = new AsyncLocalStorage();
  const caller = skip => {
    const holder = {}, limit = Error.stackTraceLimit;
    Error.stackTraceLimit = 1;
    try { Error.captureStackTrace(holder, skip); } finally { Error.stackTraceLimit = limit; }
    return /(file:\/\/\/\S+?):\d+:\d+\)?\s*$/m.exec(String(holder.stack))?.[1];
  };
  const pinned = skip => {
    const store = scope.getStore();
    return store && store.readers.has(caller(skip)) ? store.instant : null;
  };
  function ReviewClockDate(...args) {
    // Date() called as a function returns the current time as a string; this also works when the
    // clock was already replaced by a class, which cannot be called without new.
    if (!new.target) return new RealDate().toString();
    const instant = args.length ? null : pinned(ReviewClockDate);
    return Reflect.construct(RealDate, instant === null ? args : [instant], new.target);
  }
  Object.setPrototypeOf(ReviewClockDate, RealDate);
  ReviewClockDate.prototype = RealDate.prototype;
  Object.defineProperties(ReviewClockDate, {name: {value: 'Date'}, length: {value: 7}});
  ReviewClockDate.now = function now() { const instant = pinned(now); return instant === null ? RealDate.now() : instant; };
  globalThis.Date = ReviewClockDate;
  return (globalThis[CLOCK] = Object.freeze({scope, realNow: () => RealDate.now()}));
}
const clock = installClock();

const renewalBytes = readFileSync(new URL('renewal.json', directory));
assert.equal(hash(renewalBytes), RENEWAL_SHA256, 'postgres_review_renewal_changed');
const renewal = JSON.parse(renewalBytes);
assert.deepEqual([renewal.schema, renewal.status], ['otziv-postgres-review-renewal-v1', 'RENEWED_NOT_AFFECTED']);
const instant = Date.parse(renewal.reviewedAt), until = Date.parse(renewal.validUntil);
assert.ok(Number.isFinite(instant) && Number.isFinite(until) && instant < until, 'postgres_review_renewal_dates');
assert.deepEqual(renewal.renewedReviews.map(item => item.path), REVIEWS, 'postgres_review_renewal_scope');
for (const item of renewal.renewedReviews) {
  const bytes = readFileSync(new URL(item.path, root));
  assert.equal(hash(bytes), item.sha256, 'postgres_review_renewal_source_changed:' + item.path);
  const parsed = JSON.parse(bytes), original = parsed.postgres || parsed;
  assert.equal(original.validUntil, item.validUntil, 'postgres_review_renewal_original_expiry:' + item.path);
  assert.equal(original.reviewedAt, item.reviewedAt, 'postgres_review_renewal_original_review:' + item.path);
  // Replaying as of the renewal is honest only while every original review was still in force then.
  assert.ok((item.reviewedAt === undefined || Date.parse(item.reviewedAt) <= instant) && instant < Date.parse(item.validUntil),
    'postgres_review_renewal_outside_original_window:' + item.path);
}
assert.equal(C69_REVIEW_UNTIL, renewal.renewedReviews.at(-1).validUntil, 'postgres_review_renewal_c69_origin');
assert.deepEqual(renewal.lineageReplays.map(item => [item.module, item.validUntil]),
  [['postgres-c64-quic-extension.mjs', QUIC_REVIEW_EXTENDED_UNTIL]], 'postgres_review_renewal_lineage');
assert.ok(instant < Date.parse(QUIC_REVIEW_EXTENDED_UNTIL), 'postgres_review_renewal_lineage_window');
for (const [path, sha256] of Object.entries(renewal.evidence)) {
  assert.match(path, /^debian-tracker\/CVE-\d{4}-\d+\.html$/, 'postgres_review_renewal_evidence_path');
  assert.equal(hash(readFileSync(new URL(path, directory))), sha256, 'postgres_review_renewal_evidence_changed:' + path);
}
const renewed = new Map();
for (const decision of renewal.decisions) {
  assert.ok(!renewed.has(key(decision)), 'postgres_review_renewal_duplicate');
  assert.ok(renewal.implementations[decision.implementation], 'postgres_review_renewal_implementation');
  assert.equal(decision.debianTrixie, 'no-dsa', 'postgres_review_renewal_debian_status');
  assert.equal(decision.evidence, 'debian-tracker/' + decision.cve + '.html', 'postgres_review_renewal_evidence');
  assert.ok(renewal.evidence[decision.evidence], 'postgres_review_renewal_evidence_missing');
  renewed.set(key(decision), decision);
}
const implementations = Object.entries(renewal.implementations).map(([name, item]) =>
  ({name, absent: new RegExp(item.absent, 'i'), present: item.present}));

export const POSTGRES_REVIEW_RENEWED_AT = renewal.reviewedAt;
export const POSTGRES_REVIEW_RENEWAL_UNTIL = renewal.validUntil;
const instantOf = now => now instanceof Date ? now.getTime() : now;
export const postgresReviewRenewalOpen = (now = clock.realNow()) =>
  Number.isFinite(instantOf(now)) && instant <= instantOf(now) && instantOf(now) < until;

// Runs fn with the renewed review modules reading reviewedAt; refuses outside the renewal window.
export function withPostgresReviewRenewal(fn, now = clock.realNow()) {
  assert.ok(postgresReviewRenewalOpen(now), 'postgres_review_renewal_expired');
  return clock.scope.run({instant, readers: READERS}, fn);
}

// For test files that replay the historical PostgreSQL lineage: the rest of the current execution and
// everything it schedules read the renewal instant in the listed modules only.
export function enterPostgresReviewRenewal(now = clock.realNow()) {
  assert.ok(postgresReviewRenewalOpen(now), 'postgres_review_renewal_expired');
  clock.scope.enterWith({instant, readers: READERS});
}

// Every subtracted finding must be one the renewal re-reviewed, unchanged and still without a Debian fix.
export function verifyRenewedDecisions(decisions) {
  assert.ok(Array.isArray(decisions), 'postgres_review_renewal_decisions');
  assert.equal(new Set(decisions.map(key)).size, decisions.length, 'postgres_review_renewal_duplicate_decision');
  for (const decision of decisions) {
    const item = renewed.get(key(decision));
    assert.ok(item, 'postgres_review_renewal_unknown_decision:' + key(decision));
    assert.deepEqual([decision.state, decision.justification, decision.fixedHighOrCritical, decision.unfixedHighOrCritical],
      ['not_affected', item.justification, false, true], 'postgres_review_renewal_decision_changed:' + key(decision));
  }
  return decisions.length;
}

// The affected implementations stay absent and the inventoried libraries stay present in the runtime.
export function verifyRenewedRuntime(candidate) {
  const inventory = candidate?.inventory;
  assert.ok(inventory && typeof inventory === 'object', 'postgres_review_renewal_inventory');
  const paths = Object.keys(inventory);
  for (const item of implementations) {
    const found = paths.filter(path => item.absent.test(path));
    assert.deepEqual(found, [], 'postgres_review_renewal_implementation_present:' + item.name);
    for (const path of item.present)
      assert.ok(inventory[path]?.kind === 'file' && /^[a-f0-9]{64}$/.test(inventory[path].sha256 || ''),
        'postgres_review_renewal_library_missing:' + path);
  }
}

// The published C69 receipt carries exactly the renewed decisions of the exact renewed runtime.
// read takes repository paths, like the evidence reader of the activation checks.
export async function verifyRenewedActiveImage(read = path => readFile(new URL('../../' + path, root))) {
  const {receipt, runtime} = renewal.activeImage;
  const receiptBytes = await read('infrastructure/runtime-security/' + receipt.path);
  const runtimeBytes = await read('infrastructure/runtime-security/' + runtime.path);
  assert.equal(hash(receiptBytes), receipt.sha256, 'postgres_review_renewal_receipt_changed');
  assert.equal(hash(runtimeBytes), runtime.sha256, 'postgres_review_renewal_runtime_changed');
  const published = JSON.parse(receiptBytes).postgres;
  assert.equal(published.runtimeProofSha256, runtime.sha256, 'postgres_review_renewal_runtime_binding');
  assert.equal(verifyRenewedDecisions(published.decisions), renewed.size, 'postgres_review_renewal_decision_count');
  const candidate = JSON.parse(gunzipSync(runtimeBytes)).candidate;
  assert.equal(candidate.reference, published.immutableImageId, 'postgres_review_renewal_runtime_identity');
  verifyRenewedRuntime(candidate);
  return {reference: renewal.activeImage.reference, imageConfigId: published.imageConfigId, decisions: renewed.size};
}

// The C69 receipt functions with the renewal applied; the replayed functions themselves are unchanged.
export async function c69Receipt(report, bytes, id, runtimeBytes, revision) {
  const receipt = await withPostgresReviewRenewal(() => replayedC69Receipt(report, bytes, id, runtimeBytes, revision));
  verifyRenewedRuntime(JSON.parse(gunzipSync(runtimeBytes)).candidate);
  verifyRenewedDecisions(receipt.decisions);
  return receipt;
}

export async function adjudicateC69(report, bytes, id, scratch) {
  const output = join(scratch, 'postgres-runtime-c69.json.gz');
  try {
    await run(process.platform === 'win32' ? 'python' : 'python3', ['-B', fileURLToPath(new URL('postgres-c69-inspection.py', root)),
      '--candidate', id, '--output', output, '--temporary-directory', scratch], {timeoutMs: 600000});
    return await c69Receipt(report, bytes, id, await readFile(output), report.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision']);
  } catch (error) {
    return {schema: 'otziv-postgres-c69-adjudication-v1', status: 'REJECTED', decisions: [],
      reason: String(error.message).split('\n')[0].slice(0, 180)};
  }
}

export function effectiveC69Summary(summary, receipt) {
  if (receipt.status !== 'EXACT_RUNTIME_VERIFIED') return {...summary, result: 'FAIL'};
  verifyRenewedDecisions(receipt.decisions);
  return withPostgresReviewRenewal(() => replayedC69Summary(summary, receipt));
}
