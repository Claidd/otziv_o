import assert from 'node:assert/strict';
import { isDeepStrictEqual } from 'node:util';
import { gunzipSync } from 'node:zlib';
import { hash } from './ssl-refresh.mjs';
import { C48_KEYCLOAK_REFERENCE as parentRef, C48_KEYCLOAK_CONFIG as parentId } from './postgres-c51-activation.mjs';

const root = 'infrastructure/runtime-security/';
export const proof = root + 'proofs/c66-keycloak/';
export const manifest = root + 'reviewed-images-c66-keycloak.json';
const capturePath = root + 'proofs/c64-postgres/rehearsal/capture.json';
const c64 = 'ghcr.io/claidd/otziv-security@sha256:424d740556e05b53387471e87ce10c8e11399bef1b2f97aad294dd9c955a9052';
const c64Id = 'sha256:3b23eda4460c197a4843e151e00862f8d21f102acc92fbac4aeae7b8a1e546b6';
const c64Acceptance = { path: root + 'proofs/c64-postgres/acceptance.json',
  sha256: '3163127cb0ba9455d51bf69a11a095bb00d885fceecdce50d2fba726e87ee56c' };
const provider = 'opt/keycloak/providers/otziv-security-generation.jar';
const generated = ['generated-bytecode.jar', 'transformed-bytecode.jar', 'quarkus-application.dat'].map(
  name => 'opt/keycloak/lib/quarkus/' + name);
const source = 'infrastructure/keycloak/security-generation/';
export const replaySources = [root + 'passkeys-c66-rehearsal.py', source + 'c14-migration-fix/private-runtime.py',
  ...['configure-passkeys.mjs', 'provision-passkeys.mjs', 'provision.mjs'].map(name => source + name)];
export const inspectionSources = ['passkeys-c66-inspection.py', 'apt-c48-inspection.py', 'ssl-refresh-inspection.py'];
const sameId = (actual, id, ref) => assert.ok([id, ref.split('@')[1]].includes(actual), 'c66_wrong_docker_id');
const configurationFields = ['User', 'WorkingDir', 'Entrypoint', 'Cmd', 'Env', 'Healthcheck', 'ExposedPorts',
  'Volumes', 'StopSignal', 'Labels'];
const checks = ['accepted_private_dump', 'accepted_critical_fingerprints', 'local_docker_only', 'internal_network',
  'accepted_stable_tables_restored', 'restored_critical_records_exact', 'source_login', 'candidate_login',
  'candidate_preserves_credentials_roles', 'unauthenticated_provider_denied', 'realm_configuration_true',
  'realm_configuration_false', 'issuer_did_not_migrate_schema', 'configuration_preserves_credentials_roles',
  'no_host_ports', ...['same-volume', 'fresh-restore'].flatMap(suffix => ['_login', '_all_tables_exact', '_credentials_roles_exact']
    .map(check => suffix + check))];

export function validateC66Rehearsal(replay, capture, publication) {
  assert.equal(replay.mode, 'PUBLISHED_DIGEST', 'c66_local_preflight_cannot_activate');
  assert.deepEqual([replay.schema, replay.result, replay.productionAccess, replay.privateRowsPublished, replay.publishedPorts],
    ['otziv-passkey-c66-replay-v1', 'PASS', false, false, 0]);
  assert.deepEqual([replay.parent, replay.postgres, replay.candidate], [parentRef, c64, publication.reference]);
  sameId(replay.imageIds.parent, parentId, parentRef);
  sameId(replay.imageIds.postgres, c64Id, c64);
  sameId(replay.imageIds.candidate, publication.imageId, publication.reference);
  assert.equal(replay.captureSha256, hash(capture));
  assert.equal(replay.captureSha256, 'c726eb8278548419ca52225695b2e0e20bb63f780fb02ebf3079aeef329ab351');
  const prior = JSON.parse(capture);
  assert.deepEqual([prior.result, prior.dumpSha256, prior.stableTableCount], ['PASS', replay.dumpSha256, 102]);
  assert.equal(replay.tableCount, prior.stableTableCount);
  assert.deepEqual(replay.ownedResourcesRemaining, { container: 0, network: 0, volume: 0 });
  assert.ok(replay.checks.every(check => check.passed === true));
  for (const name of checks) assert.equal(replay.checks.filter(check => check.name === name).length, 1, name);
  for (const phase of ['source-kc', 'candidate-kc', 'same-volume-kc', 'fresh-restore-kc']) {
    assert.equal(replay.keycloakChecks[phase]?.adminRead, true);
    for (const check of ['oidc_discovery', 'health_ready', 'existing_admin_read']) {
      assert.ok(replay.checks.some(row => row.name === phase + '_' + check));
    }
  }
}

export function validateC66Runtime(before, after, parentPublication, publication, registry) {
  assert.deepEqual([after.reference, after.containerExecuted], [publication.reference, false]);
  sameId(after.imageId, publication.imageId, publication.reference);
  assert.deepEqual(after.rootfs, registry.rootfs.diff_ids);
  assert.deepEqual(after.rootfs.slice(0, before.rootfs.length), before.rootfs);
  assert.ok(after.rootfs.length > before.rootfs.length);
  assert.deepEqual(after.configuration, Object.fromEntries(configurationFields.map(k => [k, registry.config[k] ?? null])));
  const expected = structuredClone(before.configuration);
  expected.Labels['com.otziv.publication.revision'] = publication.commit;
  assert.deepEqual(after.configuration, expected, 'c66_launch_configuration_changed');
  assert.equal(before.inventory[provider].sha256, parentPublication.providerJarSha256);
  assert.equal(after.inventory[provider].sha256, publication.providerJarSha256);
  assert.notEqual(publication.providerJarSha256, parentPublication.providerJarSha256);
  const allowed = new Set([provider, ...generated]);
  const changed = [...new Set([...Object.keys(before.inventory), ...Object.keys(after.inventory)])]
    .filter(path => !isDeepStrictEqual(before.inventory[path], after.inventory[path]));
  assert.deepEqual([...changed].sort(), [...allowed].sort(), 'c66_unexpected_filesystem_delta');
  for (const path of changed) {
    const {sha256: oldHash, ...oldFile} = before.inventory[path];
    const {sha256: newHash, ...newFile} = after.inventory[path];
    assert.equal(oldFile.kind, 'file');
    assert.equal(newFile.kind, 'file');
    assert.match(newHash, /^[a-f0-9]{64}$/);
    assert.notEqual(newHash, oldHash);
    assert.deepEqual(newFile, oldFile, 'c66_file_permissions_changed:' + path);
  }
}

export async function validateC66Acceptance(entry, publication, read, validateParent) {
  assert.deepEqual([entry.manifest.path, entry.publication.path, entry.anonymous.path],
    [manifest, proof + 'publication/publication.json', proof + 'anonymous/anonymous-download.json']);
  const receipt = entry.passkeyRefreshAcceptance;
  assert.deepEqual(receipt, entry.migrationAcceptance);
  assert.equal(receipt.path, proof + 'acceptance.json');
  const bytes = await read(receipt.path);
  assert.equal(hash(bytes), receipt.sha256);
  const acceptance = JSON.parse(bytes);
  assert.deepEqual([acceptance.schema, acceptance.result, acceptance.reference, acceptance.imageConfigId],
    ['otziv-passkey-c66-acceptance-v1', 'PASS', publication.reference, publication.imageId]);
  const bound = async name => {
    const resource = await read(proof + name);
    assert.equal(acceptance.files[name], hash(resource), 'c66_unbound_evidence:' + name);
    return resource;
  };
  const parentBytes = await read(root + 'c66-parent-keycloak.json');
  assert.equal(hash(parentBytes), 'f165cd40404e20ad65b7922ad368d1698f736d8171433b69351c75c07e53f33f');
  const parent = JSON.parse(parentBytes);
  const baseline = await read(root + 'reviewed-images.json');
  assert.equal(parent.reference, parentRef);
  await validateParent(JSON.parse(baseline).images.find(image => image.component === 'keycloak'), parent, baseline, read);
  const parentPublication = JSON.parse(await read(parent.publication.path));
  assert.equal(parentPublication.imageId, parentId);
  const previous = JSON.parse(gunzipSync(await read(root + 'proofs/c48-keycloak/inspection/runtime.json.gz'))).candidate;
  const registry = await read(proof + 'publication/registry-amd64-config.json');
  assert.equal('sha256:' + hash(registry), publication.imageId);
  const runtime = JSON.parse(gunzipSync(await bound('inspection/runtime.json.gz')));
  assert.equal(runtime.schema, 'otziv-passkey-c66-runtime-v1');
  validateC66Runtime(previous, runtime.candidate, parentPublication, publication, JSON.parse(registry));
  const replay = JSON.parse(await bound('rehearsal/replay.json'));
  validateC66Rehearsal(replay, await read(capturePath), publication);
  for (const [sources, names] of [[replay.sources, replaySources], [runtime.sources, inspectionSources]]) {
    assert.deepEqual(Object.keys(sources).sort(), [...names].sort());
    for (const name of names) {
      const archived = 'executed/' + name.split('/').at(-1) + '.txt';
      assert.equal(hash(await bound(archived)), sources[name], 'c66_wrong_executed_harness:' + name);
    }
  }
  return acceptance;
}

export async function coupleC64WithC66(readiness, entry, read, validateParent) {
  assert.deepEqual(readiness?.postgresC64Acceptance, c64Acceptance, 'c66_requires_accepted_c64');
  assert.deepEqual([readiness.postgresReference, readiness.postgresConfigId], [c64, c64Id]);
  assert.deepEqual(readiness.postgresC51Pair, {keycloakReference: parentRef, keycloakConfigId: parentId});
  assert.deepEqual(readiness.ordinaryDeploymentUpgradeAuthorized, false);
  const publication = JSON.parse(await read(entry.publication.path));
  const accepted = await validateC66Acceptance(entry, publication, read, validateParent);
  return {...readiness, requiredKeycloakReference: publication.reference, requiredKeycloakConfigId: accepted.imageConfigId,
    acceptancePath: entry.migrationAcceptance.path, proofSha256: entry.migrationAcceptance.sha256};
}
