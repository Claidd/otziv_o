import assert from 'node:assert/strict';
import test from 'node:test';
import {readFile} from 'node:fs/promises';
import {coupleC64WithC66, manifest as passkeyManifest, validateC66Runtime, validateC66Rehearsal} from './passkeys-c66-activation.mjs';
import {validateReviewedDefaults} from './reviewed-image-defaults.mjs';

test('C66 requires the registered C64 digest in every PostgreSQL Compose default', async () => {
  const source = await readFile(new URL('./reviewed-images.json', import.meta.url));
  const index = {schema: 'otziv-reviewed-image-activations-v1', images: [
    {component: 'keycloak', manifest: {path: passkeyManifest}}
  ]};
  const verify = rows => validateReviewedDefaults(rows, source, index, async () => assert.fail('unexpected evidence read'));
  await assert.rejects(verify([]), /ci_postgres_activation_ambiguous/);
  const postgres = JSON.parse(await readFile(new URL('./c69-postgres-parent.json', import.meta.url)));
  assert.equal(postgres.manifest.path, 'infrastructure/runtime-security/reviewed-images-c64-postgres.json');
  index.images.push(postgres);
  const references = ['compose.yaml', 'compose.prod-local.yaml', 'docker-compose.yaml'].map(path => ({path, service: 'keycloak-postgres'}));
  await assert.rejects(verify([{image: 'wrong', references}]), /ci_postgres_compose_activation_mismatch/);
  await assert.rejects(verify([{image: postgres.reference, references: references.slice(1)}]), /ci_postgres_compose_coverage/);
});

test('local and historical replays cannot activate a published C66', async () => {
  const capture = await readFile(new URL('./proofs/c64-postgres/rehearsal/capture.json', import.meta.url));
  const previous = JSON.parse(await readFile(new URL('./proofs/c64-postgres/rehearsal/replay.json', import.meta.url)));
  assert.throws(() => validateC66Rehearsal({...previous, mode: 'LOCAL_PREFLIGHT'}, capture, {}));
  assert.throws(() => validateC66Rehearsal({...previous, mode: 'PUBLISHED_DIGEST'}, capture, {}));
});

test('C66 requires the exact accepted C64 and its C48 rollback pairing before reading any issuer proof', async () => {
  const db = JSON.parse(await readFile(new URL('./proofs/c64-postgres/acceptance.json', import.meta.url)));
  const receipt = {path: 'infrastructure/runtime-security/proofs/c64-postgres/acceptance.json',
    sha256: '3163127cb0ba9455d51bf69a11a095bb00d885fceecdce50d2fba726e87ee56c'};
  const current = {postgresC64Acceptance: receipt, postgresReference: db.reference, postgresConfigId: db.imageConfigId,
    postgresC51Pair: {keycloakReference: db.pair.keycloak.reference, keycloakConfigId: db.pair.keycloak.imageConfigId},
    ordinaryDeploymentUpgradeAuthorized: false};
  for (const change of [{postgresC64Acceptance: undefined}, {postgresC64Acceptance: {...receipt, sha256: 'other'}},
    {postgresReference: db.parentReference}, {postgresConfigId: db.parentConfigId}, {postgresC51Pair: {}},
    {ordinaryDeploymentUpgradeAuthorized: true}]) {
    let read = false;
    await assert.rejects(coupleC64WithC66({...current, ...change}, {}, () => {read = true;}));
    assert.equal(read, false);
  }
});

test('only the provider and three optimized Quarkus files can change; launch configuration and file modes remain bound', () => {
  const paths = ['opt/keycloak/providers/otziv-security-generation.jar',
    ...['generated-bytecode.jar', 'transformed-bytecode.jar', 'quarkus-application.dat'].map(n => 'opt/keycloak/lib/quarkus/' + n)];
  const configuration = Object.fromEntries(['User', 'WorkingDir', 'Entrypoint', 'Cmd', 'Env', 'Healthcheck', 'ExposedPorts',
    'Volumes', 'StopSignal'].map(k => [k, null]));
  configuration.Labels = {'com.otziv.publication.revision': 'old'};
  const row = sha256 => ({kind:'file', mode:420, uid:1000, gid:0, sha256});
  const before = {rootfs:['parent'], configuration, inventory:Object.fromEntries(paths.map(p => [p,row('a'.repeat(64))]))};
  const after = structuredClone(before);
  after.rootfs.push('child');
  after.reference = 'fixture@sha256:example';
  after.imageId = 'test-config';
  after.containerExecuted = false;
  after.configuration.Labels['com.otziv.publication.revision'] = 'new';
  for (const path of paths) after.inventory[path].sha256 = 'b'.repeat(64);
  const check = image => validateC66Runtime(before, image, {providerJarSha256:'a'.repeat(64)},
    {reference:after.reference,imageId:after.imageId,commit:'new',providerJarSha256:'b'.repeat(64)},
    {rootfs:{diff_ids:after.rootfs},config:after.configuration});
  check(after);
  for (const mutate of [v => {v.configuration.Cmd = ['other'];}, v => {v.inventory[paths[0]].mode = 493;},
    v => {v.inventory['opt/keycloak/bin/kc.sh'] = row('c'.repeat(64));}, v => {delete v.inventory[paths[1]];}]) {
    const variant = structuredClone(after);
    mutate(variant);
    assert.throws(() => check(variant));
  }
});
