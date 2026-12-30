import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {gunzipSync} from 'node:zlib';
import {coupleC72} from './postgres-c72-activation.mjs';

const root = 'infrastructure/runtime-security/';
const dir = root + 'proofs/c74-keycloak/';
const parentDir = root + 'proofs/c71-keycloak/';
const fingerprint = bytes => createHash('sha256').update(bytes).digest('hex');
const unpack = bytes => JSON.parse(gunzipSync(bytes, {maxOutputLength: 8 * 1024 * 1024}));
const parentProof = 'dfce62a6765974ed13c39472257dd69c80742798ff83aace0d228daa6c71c470';
const releaseProof = 'd03cab7a6dbb05cf23b62090d6b3bbe0cfc5b6e012ecdd346b6c4bac8f2fad49';
const artifacts = {
  brotli4j: 'cd0ac4425d2c8449723c93d66ec4379faf1093eb6609ede83e49947f90a772e8',
  'native-linux-x86_64': '49e5c5bcefb2d4247d3a2859d15ae90086b4c4089e08f2a560b8ac011e61ab06',
  service: '2fee8a977d617c4904f3260eca8a294927ec5364026478f82014484e96e8bfa5',
};
const group = 'com.aayushatharva.brotli4j';
const jar = name => 'opt/keycloak/lib/lib/main/' + group + '.' + name + '-1.23.0.jar';
const loadParent = async read => {
  const bytes = await read(root + 'c72-keycloak-parent.json');
  assert.equal(fingerprint(bytes), parentProof, 'c74_unexpected_parent');
  return JSON.parse(bytes);
};

export async function validateC74Issuer(entry, publication, read) {
  const parent = await loadParent(read);
  const proof = {path: dir + 'acceptance.json', sha256: releaseProof};
  assert.deepEqual(entry.brotliRefreshAcceptance, proof);
  assert.deepEqual(entry.migrationAcceptance, proof);
  const bytes = await read(proof.path);
  assert.equal(fingerprint(bytes), releaseProof, 'c74_changed_acceptance');
  const accepted = JSON.parse(bytes);
  assert.equal(accepted.schema, 'otziv-keycloak-c74-acceptance-v1');
  assert.equal(accepted.result, 'PASS');
  assert.equal(accepted.parent, parent.reference);
  for (const key of ['reference', 'run', 'attempt', 'commit', 'imageId'])
    assert.equal(accepted[key], publication[key], 'c74_identity_' + key);
  for (const {path, sha256: expected} of accepted.files)
    assert.equal(fingerprint(await read(root + path)), expected, 'c74_changed_evidence:' + path);

  const original = JSON.parse(await read(parent.publication.path));
  assert.equal(publication.providerJarSha256, original.providerJarSha256, 'c74_provider_changed');
  const originalRuntime = unpack(await read(parentDir + 'inspection/runtime.json.gz')).candidate;
  const {candidate, sources} = unpack(await read(dir + 'inspection/runtime.json.gz'));
  for (const name of ['passkeys-c66-inspection.py','apt-c48-inspection.py','ssl-refresh-inspection.py'])
    assert.equal(sources[name], fingerprint(await read(root + name)));
  assert.equal(candidate.containerExecuted, false);
  assert.equal(candidate.reference, publication.reference);
  assert.ok([publication.imageId, publication.reference.split('@')[1]].includes(candidate.imageId));
  const config = await read(dir + 'publication/registry-amd64-config.json');
  assert.equal('sha256:' + fingerprint(config), publication.imageId);
  assert.deepEqual(candidate.rootfs, JSON.parse(config).rootfs.diff_ids);
  // Each replacement adds one layer. The offline version check adds one more.
  assert.deepEqual(candidate.rootfs.slice(0, -4), originalRuntime.rootfs, 'c74_rootfs_parent');
  const expectedConfig = originalRuntime.configuration;
  expectedConfig.Labels['com.otziv.publication.revision'] = publication.commit;
  assert.deepEqual(candidate.configuration, expectedConfig, 'c74_configuration_changed');

  const raw = JSON.parse(await read(dir + 'publication/vulnerabilities.json'));
  const java = raw.Results.filter(row => row.Type === 'jar').flatMap(row => row.Packages || []);
  const packages = java.filter(item => item.Name.startsWith(group + ':'));
  assert.equal(packages.length, 3, 'c74_jar_count');
  const expectedFiles = originalRuntime.inventory;
  for (const [name, sha256] of Object.entries(artifacts)) {
    assert.ok(expectedFiles[jar(name)], 'c74_base_jar_missing');
    expectedFiles[jar(name)] = {kind:'file', mode:0o644, uid:1000, gid:0, sha256};
    const items = packages.filter(p => p.Name === group + ':' + name);
    assert.deepEqual(items.map(p => [p.FilePath, p.Version]), [[jar(name), '1.24.0']], 'c74_wrong_brotli_version');
  }
  assert.deepEqual(candidate.inventory, expectedFiles, 'c74_unrelated_runtime_change');
  const replay = JSON.parse(await read(dir + 'rehearsal.json'));
  assert.equal(replay.schema, 'otziv-keycloak-c74-rehearsal-v1');
  assert.equal(replay.result, 'PASS');
  assert.equal(replay.data, 'synthetic');
  assert.equal(replay.sourceSha256, fingerprint(await read(root + 'keycloak-c74-rehearsal.py')));
  assert.equal(replay.parent, parent.reference);
  assert.equal(replay.candidate, publication.reference);
  assert.equal(replay.postgres, accepted.postgres);
  assert.deepEqual(replay.checks, [
    'local_engine','isolated_network','baseline_health_discovery_login_refresh_admin_provider',
    'candidate_health_discovery_login_refresh_admin_provider','unchanged_schema_credentials_roles','snapshot',
    'rollback_health_discovery_login_refresh_admin_provider','rollback_data',
    'restored_health_discovery_login_refresh_admin_provider','restored_data',
  ]);
  return accepted;
}

export async function coupleC74(readiness, entry, read, validateParent) {
  // Replay the full C72/C71 database acceptance before applying the issuer-only overlay.
  const paired = await coupleC72(readiness, await loadParent(read), read, validateParent);
  const accepted = await validateC74Issuer(entry, JSON.parse(await read(entry.publication.path)), read);
  assert.equal(paired.requiredKeycloakReference, accepted.parent);
  assert.equal(paired.postgresReference, accepted.postgres);
  assert.equal(paired.postgresConfigId, accepted.postgresConfig);
  assert.deepEqual(paired.postgresC72Acceptance, accepted.postgresAcceptance);
  assert.equal(paired.ordinaryDeploymentUpgradeAuthorized, false);
  return {...paired, requiredKeycloakReference: accepted.reference, requiredKeycloakConfigId: accepted.imageId,
    acceptancePath: entry.migrationAcceptance.path, proofSha256: releaseProof};
}
