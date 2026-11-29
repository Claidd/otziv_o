import { execFileSync, spawnSync } from 'node:child_process';
import { randomBytes, randomUUID } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { setTimeout as delay } from 'node:timers/promises';
import assert from 'node:assert/strict';

const [image, postgres] = process.argv.slice(2);
assert.ok(image && postgres && [image, postgres].every(ref => /^[a-z0-9][a-z0-9.:/@_-]*$/.test(ref)));
const prefix = 'otziv-passkey-test-' + randomUUID();
const network = prefix + '-net', db = prefix + '-db', kc = prefix + '-issuer';
const env = { ...process.env, POSTGRES_DB: 'keycloak', POSTGRES_USER: 'fixture',
  POSTGRES_PASSWORD: randomBytes(32).toString('base64url'),
  KC_BOOTSTRAP_ADMIN_USERNAME: 'fixture-admin', KC_BOOTSTRAP_ADMIN_PASSWORD: randomBytes(32).toString('base64url') };
env.KC_DB_PASSWORD = env.POSTGRES_PASSWORD;
const docker = (...args) => execFileSync('docker', args, { env, encoding: 'utf8', windowsHide: true }).trim();
const themes = fileURLToPath(new URL('../keycloak/themes', import.meta.url));
try {
  docker('network', 'create', network);
  docker('run', '-d', '--name', db, '--network', network, '--network-alias', 'db',
    '-e', 'POSTGRES_DB', '-e', 'POSTGRES_USER', '-e', 'POSTGRES_PASSWORD', postgres);
  docker('run', '-d', '--name', kc, '--network', network, '-p', '127.0.0.1::8080',
    '-v', themes + ':/opt/keycloak/themes:ro', '-e', 'KC_BOOTSTRAP_ADMIN_USERNAME', '-e', 'KC_BOOTSTRAP_ADMIN_PASSWORD',
    '-e', 'KC_DB=postgres', '-e', 'KC_DB_URL=jdbc:postgresql://db:5432/keycloak',
    '-e', 'KC_DB_USERNAME=fixture', '-e', 'KC_DB_PASSWORD', image, 'start-dev');
  const address = docker('port', kc, '8080/tcp');
  assert.match(address, /^127\.0\.0\.1:\d+$/);
  const url = 'http://localhost:' + address.split(':')[1];
  const deadline = Date.now() + 240_000;
  while (true) {
    const ready = await fetch(url + '/realms/master/.well-known/openid-configuration', {
      signal: AbortSignal.timeout(2000)
    }).then(response => response.ok).catch(() => false);
    if (ready) break;
    assert.ok(Date.now() < deadline && docker('inspect', '-f', '{{.State.Running}}', kc) === 'true', 'issuer startup failed');
    await delay(1000);
  }
  const result = spawnSync(process.execPath, [fileURLToPath(new URL('./passkey-issuer.mjs', import.meta.url)), url],
    { env, stdio: 'inherit', timeout: 600_000, windowsHide: true });
  if (result.error) throw result.error;
  assert.equal(result.status, 0, 'passkey browser proof failed');
} finally {
  for (const name of [kc, db]) spawnSync('docker', ['rm', '-fv', name], { stdio: 'ignore', windowsHide: true });
  spawnSync('docker', ['network', 'rm', network], { stdio: 'ignore', windowsHide: true });
}
