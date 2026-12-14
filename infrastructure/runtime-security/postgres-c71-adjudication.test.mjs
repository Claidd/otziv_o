import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {gunzipSync} from 'node:zlib';
import {c71Receipt, effectiveC71Summary} from './postgres-c71-adjudication.mjs';
import {combinedScanSummary} from './scan-verdict.mjs';

const root = new URL('./proofs/c69-postgres/publication/', import.meta.url);
const bytes = readFileSync(new URL('vulnerabilities.json', root));
const runtime = readFileSync(new URL('vulnerabilities.runtime-c69.json.gz', root));
const old = JSON.parse(readFileSync(new URL('vulnerabilities.adjudications.json', root))).postgres;

test('C71 rejects a replay of the previous PostgreSQL image', async () => {
  const data = JSON.parse(gunzipSync(runtime));
  const report = JSON.parse(bytes);
  await assert.rejects(c71Receipt(report, bytes, data.candidate.reference, runtime,
    report.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision']), assert.AssertionError);
});

test('C71 rejects a substituted receipt or a failed runtime inspection', () => {
  assert.throws(() => effectiveC71Summary({}, old), assert.AssertionError);
  const summary = {high: 1, critical: 0, blockingFixedHighOrCritical: 1, unfixedHighOrCritical: 0};
  const postgres = {schema: 'otziv-postgres-c71-adjudication-v1', status: 'REJECTED', decisions: []};
  assert.equal(combinedScanSummary(summary, {postgres}).result, 'FAIL');
});
