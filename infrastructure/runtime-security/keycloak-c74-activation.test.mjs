import assert from 'node:assert/strict';
import test from 'node:test';
import {createEvidenceReader} from './reviewed-image-defaults.mjs';
import {validateC74Issuer} from './keycloak-c74-activation.mjs';

const root = 'infrastructure/runtime-security/';
const dir = root + 'proofs/c74-keycloak/';
const read = await createEvidenceReader(process.cwd());
const json = async path => JSON.parse(await read(path));
const publication = await json(dir + 'publication/publication.json');
const entry = {...(await json(dir + 'activation-draft.json')).entry, ...await json(dir + 'transition.json')};

test('C74 binds the reviewed JARs and rollback to the exact C72 PostgreSQL image', async () => {
  const receipt = await validateC74Issuer(entry, publication, read);
  const database = await json(root + 'proofs/c72-postgres/publication/publication.json');
  assert.equal(receipt.postgres, database.reference);
  assert.equal(receipt.postgresConfig, database.imageId);
  assert.equal(receipt.parent, (await json(root + 'c72-keycloak-parent.json')).reference);
});

test('C74 rejects a different issuer, provider or migration receipt', async () => {
  await assert.rejects(validateC74Issuer(entry, {...publication, reference:'other'}, read), /c74_identity_reference/);
  await assert.rejects(validateC74Issuer(entry, {...publication, providerJarSha256:'other'}, read), /c74_provider_changed/);
  await assert.rejects(validateC74Issuer({...entry, migrationAcceptance:undefined}, publication, read), assert.AssertionError);
});

test('C74 rejects any substituted inventory, rehearsal, recipe or package scan', async () => {
  for (const file of [dir + 'inspection/runtime.json.gz', dir + 'rehearsal.json', dir + 'publication/vulnerabilities.json',
    root + 'builds/c74-keycloak/Dockerfile', root + 'keycloak-c74-rehearsal.py']) {
    await assert.rejects(validateC74Issuer(entry, publication, async path =>
      path === file ? Buffer.from('tampered') : read(path)), /c74_changed_evidence/);
  }
});
