import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import {validateC64Acceptance} from './postgres-c64-activation.mjs';
import {summarizeReport} from './scan.mjs';
import {enterPostgresReviewRenewal} from './postgres-review-renewal.mjs';

// Historical PostgreSQL proofs replay as of the review renewal of 2026-12-05.
enterPostgresReviewRenewal();

const folder = 'infrastructure/runtime-security/proofs/c64-postgres/';
const read = path => readFile(new URL('../../'+path,import.meta.url));
const json = async path => JSON.parse(await read(path));

test('the activated 17.12 credential database is the published and rehearsed image',async()=>{
  const entry = await json('infrastructure/runtime-security/c69-postgres-parent.json');
  const accepted = await validateC64Acceptance(entry,read);
  const replay = await json(accepted.replayPath);
  assert.equal(replay.candidatePostgres,entry.reference);
  assert.equal(replay.candidateDatabase.serverVersion,'17.12');
  assert.equal(replay.ownedResourcesRemaining.container,0);
  const changed = structuredClone(entry);
  changed.databaseTransition = {...entry.databaseTransition,sha256:'0'.repeat(64)};
  await assert.rejects(validateC64Acceptance(changed,read));
});

