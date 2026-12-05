import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import {C51_REQUIRED_CHECKS, validatePostgresRehearsal} from './postgres-c51-activation.mjs';
import {C69_PARENT, C69_PARENT_CONFIG} from './postgres-c69-adjudication.mjs';
import {C66_KEYCLOAK_REFERENCE, validateC69Acceptance} from './postgres-c69-activation.mjs';

const read = path => readFile(new URL('../../'+path,import.meta.url));
const json = async path => JSON.parse(await read(path));

test('the activated OpenSSL refresh is the published image rehearsed with the active C66 issuer',async()=>{
  const index = await json('infrastructure/runtime-security/reviewed-image-activations.json');
  const entry = index.images.find(item=>item.component==='postgres');
  const accepted = await validateC69Acceptance(entry,read);
  const replay = await json(accepted.replayPath);
  assert.equal(replay.candidatePostgres,entry.reference);
  assert.equal(replay.candidate,C66_KEYCLOAK_REFERENCE);
  assert.equal(replay.candidateDatabase.serverVersion,'17.12');
  assert.equal(replay.ownedResourcesRemaining.container,0);
  const changed = structuredClone(entry);
  changed.databaseTransition = {...entry.databaseTransition,sha256:'0'.repeat(64)};
  await assert.rejects(validateC69Acceptance(changed,read));
});

test('the C69 rehearsal does not satisfy a transition that names another issuer',async()=>{
  const index = await json('infrastructure/runtime-security/reviewed-image-activations.json');
  const accepted = await validateC69Acceptance(index.images.find(item=>item.component==='postgres'),read);
  // Without an explicit issuer the shared validator keeps requiring the earlier C48 pairing.
  const earlier = {generation:'c69',source:C69_PARENT,sourceConfig:C69_PARENT_CONFIG,sourceVersion:'17.12',targetVersion:'17.12',
    checks:[...C51_REQUIRED_CHECKS,'server_version_unchanged','postgres_indexes_valid']};
  await assert.rejects(validatePostgresRehearsal(accepted,read,earlier),/postgres_c51_rehearsal_issuer/);
});
