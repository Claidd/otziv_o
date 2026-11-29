import assert from 'node:assert/strict';
import { createAdminRequest, provision } from './provision-passkeys.mjs';

// The deployment and local smoke runners pass credentials on stdin only.
try {
  const [base, realm, mobile, enabled] = process.argv.slice(2);
  const url = new URL(base);
  assert.ok(url.protocol === 'http:' && ['localhost', '127.0.0.1'].includes(url.hostname)
    && !url.username && !url.password && !url.search && !url.hash, 'private_keycloak_loopback_required');
  assert.ok(realm && mobile && ['true', 'false'].includes(enabled), 'passkey_configuration_invalid');
  process.stdin.setEncoding('utf8');
  let input = '';
  for await (const chunk of process.stdin) {
    input += chunk;
    assert.ok(input.length < 8192, 'invalid_admin_input');
  }
  const [username, password, ...extra] = input.replace(/\r\n/g, '\n').replace(/\n$/, '').split('\n');
  assert.ok(username && password && !extra.length, 'invalid_admin_input');
  const response = await fetch(base + '/realms/master/protocol/openid-connect/token', {
    method: 'POST', redirect: 'error', signal: AbortSignal.timeout(20_000),
    body: new URLSearchParams({ grant_type: 'password', client_id: 'admin-cli', username, password })
  });
  assert.ok(response.ok, 'issuer_admin_authentication_failed');
  const tokens = await response.json();
  const request = createAdminRequest({ url: base, accessToken: tokens.access_token, refreshToken: tokens.refresh_token });
  const options = { clientIds: ['otziv-frontend', mobile], passkeys: enabled === 'true' };
  const plan = await provision(request, realm, options);
  await provision(request, realm, { ...options, apply: true, expectedPlanHash: plan.planHash });
  console.log(options.passkeys ? 'Optional passkeys enabled.' : 'Optional passkeys disabled.');
} catch (error) {
  // Admin payloads and tokens must never be included in release logs.
  const code = String(error?.message ?? '').split('\n', 1)[0];
  console.error(/^[a-z][a-z_0-9]{1,95}$/.test(code) ? code : 'passkey_configuration_failed');
  process.exitCode = 1;
}
