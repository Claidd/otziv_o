import assert from 'node:assert/strict';
import test from 'node:test';
import {createEvidenceReader} from './reviewed-image-defaults.mjs';
import {validateC75Issuer} from './keycloak-c75-activation.mjs';

const root = 'infrastructure/runtime-security/';
const dir = root + 'proofs/c75-keycloak/';
const read = await createEvidenceReader(process.cwd());
const json = async path => JSON.parse(await read(path));
const publication = await json(dir + 'publication/publication.json');
const entry = {...(await json(dir + 'activation-draft.json')).entry, ...await json(dir + 'transition.json')};

test('C75 binds the migrated and restored databases to the exact C72 PostgreSQL image', async () => {
  const receipt = await validateC75Issuer(entry, publication, read);
  const database = await json(root + 'proofs/c72-postgres/publication/publication.json');
  assert.equal(receipt.postgres, database.reference);
  assert.equal(receipt.postgresConfig, database.imageId);
  assert.equal(receipt.parent, (await json(root + 'c75-keycloak-parent.json')).reference);
});

test('C75 rejects a different issuer, provider or migration receipt', async () => {
  await assert.rejects(validateC75Issuer(entry, {...publication, reference:'other'}, read), /c75_identity_reference/);
  await assert.rejects(validateC75Issuer(entry, {...publication, providerJarSha256:'other'}, read), /c75_identity_providerJarSha256/);
  await assert.rejects(validateC75Issuer({...entry, migrationAcceptance:undefined}, publication, read), assert.AssertionError);
});

test('C75 rejects any substituted rehearsal, publication or package scan', async () => {
  for (const file of [dir + 'publication/registry-amd64-config.json', dir + 'rehearsal.json', dir + 'publication/vulnerabilities.json',
    root + 'reviewed-images-c75-keycloak.json', root + 'keycloak-c75-rehearsal.py']) {
    await assert.rejects(validateC75Issuer(entry, publication, async path =>
      path === file ? Buffer.from('tampered') : read(path)), /c75_evidence_changed/);
  }
});

test('C75 requires the reviewed recipe and exact parent before a migration', async () => {
  for (const path of [root + 'c75-keycloak-parent.json', 'infrastructure/keycloak/security-generation/Dockerfile.c75']) {
    await assert.rejects(validateC75Issuer(entry, publication, p =>
      p === path ? Buffer.from('different') : read(p)), /c75_(parent|recipe)_changed/);
  }
});
