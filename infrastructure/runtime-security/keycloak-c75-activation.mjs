import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {coupleC74} from './keycloak-c74-activation.mjs';
import {C75_POLICY} from './keycloak-runtime-dependencies.mjs';

const root = 'infrastructure/runtime-security/';
const dir = root + 'proofs/c75-keycloak/';
const parentDir = root + 'proofs/c74-keycloak/';
const hash = data => createHash('sha256').update(data).digest('hex');
const parentHash = '4bf6e6876575b91f107bc9701423a5451554b3e6c75ad2ebc5240b97a1e9104e';
const acceptanceHash = 'e6c43415f38ae7bba694aaf86660ed7074b4132b87d41cca75b9baad5e8a209f';

async function loadParent(read) {
  const bytes = await read(root + 'c75-keycloak-parent.json');
  assert.equal(hash(bytes), parentHash, 'c75_parent_changed');
  return JSON.parse(bytes);
}

export async function validateC75Issuer(entry, publication, read) {
  const parent = await loadParent(read);
  const proof = {path: dir + 'acceptance.json', sha256: acceptanceHash};
  assert.deepEqual(entry.versionRefreshAcceptance, proof, 'c75_version_proof');
  assert.deepEqual(entry.migrationAcceptance, proof, 'c75_migration_proof');
  const bytes = await read(proof.path);
  assert.equal(hash(bytes), acceptanceHash, 'c75_acceptance_changed');
  const accepted = JSON.parse(bytes);
  assert.equal(accepted.schema, 'otziv-keycloak-c75-acceptance-v1');
  assert.equal(accepted.result, 'PASS');
  assert.equal(accepted.parent, parent.reference);
  for (const key of ['reference','commit','run','attempt','imageId','providerJarSha256','dockerfileSha256'])
    assert.equal(publication[key], accepted[key], 'c75_identity_' + key);
  assert.equal(publication.knownRuntimeDependencies.policy, C75_POLICY);
  assert.equal(publication.security.high + publication.security.critical, 0);
  for (const {path, sha256} of accepted.files)
    assert.equal(hash(await read(path)), sha256, 'c75_evidence_changed:' + path);
  assert.equal(hash(await read('infrastructure/keycloak/security-generation/Dockerfile.c75')),
    accepted.dockerfileSha256, 'c75_recipe_changed');
  const original = JSON.parse(await read(parent.publication.path));
  const config = async (prefix, imageId) => {
    const bytes = await read(prefix + 'publication/registry-amd64-config.json');
    assert.equal('sha256:' + hash(bytes), imageId, 'c75_config_identity');
    return JSON.parse(bytes);
  };
  const previous = await config(parentDir, original.imageId);
  const current = await config(dir, publication.imageId);
  assert.deepEqual(current.rootfs.diff_ids.slice(0, -5), previous.rootfs.diff_ids, 'c75_base_layers');
  previous.config.Labels['com.otziv.publication.revision'] = publication.commit;
  assert.deepEqual(current.config, previous.config, 'c75_runtime_config');
  assert.equal(current.config.User, '1000:0');
  const replay = JSON.parse(await read(dir + 'rehearsal.json'));
  assert.equal(replay.schema, 'otziv-keycloak-c75-rehearsal-v1');
  assert.equal(replay.result, 'PASS');
  assert.equal(replay.data, 'synthetic');
  assert.equal(replay.sourceSha256, hash(await read(root + 'keycloak-c75-rehearsal.py')));
  assert.equal(replay.parent, parent.reference);
  assert.equal(replay.candidate, publication.reference);
  assert.equal(replay.postgres, accepted.postgres);
  assert.notEqual(replay.schemaBefore, replay.schemaAfter);
  assert.equal(replay.newMigrations, 28);
  assert.deepEqual(replay.checks, [
    'local_engine','isolated_network','baseline_health_discovery_login_refresh_admin_provider',
    'before_snapshot','candidate_health_discovery_login_refresh_admin_provider',
    'preserved_users','preserved_credentials','preserved_assignments','preserved_probe',
    'preserved_roles','preserved_migrations','after_snapshot','rollback_restore',
    'rollback_health_discovery_login_refresh_admin_provider','rollback_data','restored_restore',
    'restored_health_discovery_login_refresh_admin_provider','restored_data',
  ]);
  return accepted;
}

export async function coupleC75(readiness, entry, read, validateParent) {
  const previous = await coupleC74(readiness, await loadParent(read), read, validateParent);
  const accepted = await validateC75Issuer(entry, JSON.parse(await read(entry.publication.path)), read);
  assert.equal(previous.requiredKeycloakReference, accepted.parent);
  assert.equal(previous.postgresReference, accepted.postgres);
  assert.equal(previous.postgresConfigId, accepted.postgresConfig);
  assert.deepEqual(previous.postgresC72Acceptance, accepted.postgresAcceptance);
  assert.equal(previous.ordinaryDeploymentUpgradeAuthorized, false);
  return {...previous, requiredKeycloakReference: accepted.reference, requiredKeycloakConfigId: accepted.imageId,
    acceptancePath: entry.migrationAcceptance.path, proofSha256: acceptanceHash};
}
