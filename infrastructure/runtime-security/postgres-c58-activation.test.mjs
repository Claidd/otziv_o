import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import {validateC58Acceptance} from './postgres-c58-activation.mjs';
import {effectiveC58Summary} from './postgres-c58-adjudication.mjs';
import {summarizeReport} from './scan.mjs';
import {enterPostgresReviewRenewal} from './postgres-review-renewal.mjs';

// Historical PostgreSQL proofs replay as of the review renewal of 2026-12-05.
enterPostgresReviewRenewal();

const folder = 'infrastructure/runtime-security/proofs/c58-postgres/';
const read = path => readFile(new URL('../../'+path,import.meta.url));
const json = async path => JSON.parse(await read(path));

test('the activated 17.12 credential database is the published and rehearsed image',async()=>{
  const entry = await json('infrastructure/runtime-security/c64-postgres-parent.json');
  const accepted = await validateC58Acceptance(entry,read);
  const replay = await json(accepted.replayPath);
  assert.equal(replay.candidatePostgres,entry.reference);
  assert.equal(replay.candidateDatabase.serverVersion,'17.12');
  assert.equal(replay.ownedResourcesRemaining.container,0);
  const changed = structuredClone(entry);
  changed.databaseTransition = {...entry.databaseTransition,sha256:'0'.repeat(64)};
  await assert.rejects(validateC58Acceptance(changed,read));
});

test('unreviewed findings stay visible and a source advisory cannot authorize a different version',async()=>{
  const raw = await json(folder+'publication/vulnerabilities.json');
  const receipt = (await json(folder+'publication/vulnerabilities.adjudications.json')).postgres;
  const summary = summarizeReport(raw);
  const another = effectiveC58Summary({...summary,high:summary.high+1,unfixedHighOrCritical:summary.unfixedHighOrCritical+1},receipt);
  assert.equal(another.unresolvedRiskReview,'REQUIRED');
  assert.equal(another.effectiveUnfixedHighOrCritical,1);
  const tampered = structuredClone(receipt);
  tampered.decisions.find(d=>d.state==='fixed_upstream').version='1.21.3';
  assert.throws(()=>effectiveC58Summary(summary,tampered));
});
