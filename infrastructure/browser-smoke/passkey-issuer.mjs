import assert from 'node:assert/strict';
import { createHash, randomBytes, randomUUID } from 'node:crypto';
import { chromium } from '@playwright/test';
import { createAdminRequest, provision } from '../keycloak/security-generation/provision-passkeys.mjs';

// Run against a local candidate issuer. Only the disposable realm created here is changed.
const base = new URL(process.argv[2]);
assert.ok(['localhost', '127.0.0.1'].includes(base.hostname) && base.protocol === 'http:');
const issuer = base.href.replace(/\/$/, '');
const realm = 'passkey-test-' + randomUUID();
const username = 'passkey-test-user';
const password = randomBytes(32).toString('base64url');
const callback = base.origin + '/passkey-proof-callback';
const clientIds = ['otziv-frontend', 'otziv-mobile'];
const oidc = issuer + '/realms/' + realm + '/protocol/openid-connect';

async function tokens(endpoint, params) {
  const response = await fetch(endpoint, { method: 'POST', body: new URLSearchParams(params), redirect: 'error' });
  assert.equal(response.status, 200, 'token endpoint');
  return response.json();
}

const adminTokens = await tokens(issuer + '/realms/master/protocol/openid-connect/token', {
  grant_type: 'password', client_id: 'admin-cli',
  username: process.env.KC_BOOTSTRAP_ADMIN_USERNAME, password: process.env.KC_BOOTSTRAP_ADMIN_PASSWORD
});
const admin = createAdminRequest({ url: issuer, accessToken: adminTokens.access_token, refreshToken: adminTokens.refresh_token });
const realmPath = '/admin/realms/' + realm;
let browser;
let created = false;
try {
  await admin('/admin/realms', { method: 'POST', body: { realm, enabled: true, loginTheme: 'otziv' } });
  created = true;
  for (const clientId of clientIds) {
    await admin(realmPath + '/clients', { method: 'POST', body: {
      clientId, protocol: 'openid-connect', enabled: true, publicClient: true, standardFlowEnabled: true,
      directAccessGrantsEnabled: false, redirectUris: [callback], attributes: { 'pkce.code.challenge.method': 'S256' }
    } });
  }
  await admin(realmPath + '/users', { method: 'POST', body: {
    username, firstName: 'Test', lastName: 'Passkeys', email: 'test@example.invalid', emailVerified: true,
    enabled: true, credentials: [{ type: 'password', value: password, temporary: false }]
  } });
  const options = { clientIds, passkeys: true };
  const plan = await provision(admin, realm, options);
  await provision(admin, realm, { ...options, apply: true, expectedPlanHash: plan.planHash });
  const user = (await admin(realmPath + '/users')).find(row => row.username === username);
  assert.ok(user);
  const credentialsPath = realmPath + '/users/' + user.id + '/credentials';
  const passkeys = async () => (await admin(credentialsPath)).filter(row => row.type === 'webauthn-passwordless');
  browser = await chromium.launch({
    ...(process.env.PASSKEY_TEST_BROWSER ? { executablePath: process.env.PASSKEY_TEST_BROWSER } : {})
  });
  const device = await browser.newContext();
  device.setDefaultTimeout(12_000);
  device.setDefaultNavigationTimeout(20_000);
  const page = await device.newPage();
  page.on('dialog', dialog => dialog.accept('Test key'));
  const cdp = await device.newCDPSession(page);
  await cdp.send('WebAuthn.enable');
  const { authenticatorId } = await cdp.send('WebAuthn.addVirtualAuthenticator', { options: {
    protocol: 'ctap2', transport: 'internal', hasResidentKey: true, hasUserVerification: true,
    isUserVerified: true, automaticPresenceSimulation: true
  } });

  async function authenticate(target, method, clientId = clientIds[0], registration) {
    const stage = registration || method;
    console.log('Checking ' + stage + ' with ' + clientId);
    const context = target.context();
    await context.clearCookies();
    const state = randomUUID();
    const verifier = randomBytes(32).toString('base64url');
    const query = new URLSearchParams({ client_id: clientId, scope: 'openid', response_type: 'code', state,
      redirect_uri: callback, code_challenge_method: 'S256', code_challenge: createHash('sha256').update(verifier).digest('base64url') });
    if (registration) {
      query.set('kc_action', 'webauthn-register-passwordless');
      query.set('max_age', '0');
    }
    await target.route(callback + '?*', route => route.fulfill({ contentType: 'text/plain', body: 'Callback' }), { times: 1 });
    let submitted;
    const observeAssertion = response => {
      const request = response.request();
      if (request.method() === 'POST' && new URL(response.url()).pathname.includes('/login-actions/authenticate')
          && new URLSearchParams(request.postData()).get('signature')) submitted = response;
    };
    if (method !== 'password') target.on('response', observeAssertion);
    const assertion = method !== 'password' ? new Promise(resolve => cdp.once('WebAuthn.credentialAsserted', resolve)) : null;
    const login = await target.goto(oidc + '/auth?' + query);
    assert.ok(login.ok(), stage + ' login page status ' + login.status());
    if (method === 'password') {
      if (registration) assert.equal(await target.locator('#authenticateWebAuthnButton').count(), 0);
      await target.locator('#username').fill(username);
      await target.locator('#password').fill(password);
      await target.locator('#kc-login').click();
    } else if (!submitted && new URL(target.url()).pathname !== new URL(callback).pathname) {
      const button = target.locator('#authenticateWebAuthnButton');
      if (!await button.count()) {
        const controls = await target.locator('form,button,input,a[id]').evaluateAll(items => items.map(item => item.id).filter(Boolean));
        throw Error('Passkey form unavailable on ' + new URL(target.url()).pathname + ' with controls ' + controls.join(','));
      }
      await button.click();
    }
    if (registration) await target.locator(registration === 'cancel' ? '#cancelWebAuthnAIA' : '#registerWebAuthn').click();
    if (assertion) {
      const proof = await Promise.race([assertion, new Promise(resolve => { const t=setTimeout(()=>resolve(null),10000);t.unref(); })]);
      assert.ok(proof, 'the virtual authenticator must sign the login assertion');
      if (!submitted) submitted = await target.waitForResponse(r =>
        r.request().method() === 'POST' && new URL(r.url()).pathname.includes('/login-actions/authenticate') &&
        !!new URLSearchParams(r.request().postData()).get('signature'));
      target.off('response', observeAssertion);
      if (method === 'revoked-passkey') {
        const status = submitted.status();
        assert.ok([200,400,401,403].includes(status), 'revoked assertion response status ' + status);
        await submitted.finished();
        assert.notEqual(new URL(target.url()).pathname, new URL(callback).pathname);
        return;
      }
    }
    await target.waitForURL(url => url.origin + url.pathname === callback);
    const result = new URL(target.url()).searchParams;
    assert.equal(result.get('state'), state);
    if (registration) assert.equal(result.get('kc_action_status'), registration === 'cancel' ? 'cancelled' : 'success');
    const resultTokens = await tokens(oidc + '/token', { grant_type: 'authorization_code', client_id: clientId,
      redirect_uri: callback, code: result.get('code'), code_verifier: verifier });
    const claims = JSON.parse(Buffer.from(resultTokens.access_token.split('.')[1], 'base64url'));
    assert.equal(claims.sub, user.id);
    assert.equal(claims.azp, clientId);
    assert.equal(claims.otziv_passkeys_ready, true);
    assert.match(claims.otziv_session_generation, /^v1:\d+:\d+$/);
    return claims.otziv_session_generation;
  }

  const before = await authenticate(page, 'password');
  await authenticate(page, 'password', clientIds[0], 'cancel');
  assert.equal((await passkeys()).length, 0);
  assert.equal(await authenticate(page, 'password'), before);
  await authenticate(page, 'password', clientIds[0], 'register');
  const keys = await passkeys();
  assert.equal(keys.length, 1);
  const registered = await authenticate(page, 'passkey', clientIds[1]);
  assert.notEqual(registered, before, 'enrollment invalidates the old generation');
  const otherDevice = await browser.newContext();
  otherDevice.setDefaultTimeout(12_000);
  otherDevice.setDefaultNavigationTimeout(20_000);
  const otherPage = await otherDevice.newPage();
  assert.equal(await authenticate(otherPage, 'password'), registered, 'another browser needs only the password');
  await admin(credentialsPath + '/' + encodeURIComponent(keys[0].id), { method: 'DELETE' });
  assert.equal((await passkeys()).length, 0);
  assert.equal((await cdp.send('WebAuthn.getCredentials', { authenticatorId })).credentials.length, 1);
  const sessions = async () => (await admin(realmPath + '/users/' + encodeURIComponent(user.id) + '/sessions')).map(s=>s.id).sort();
  const previousSessions = await sessions();
  await authenticate(page, 'revoked-passkey', clientIds[1]);
  assert.deepEqual(await sessions(), previousSessions, 'a removed key must not start a session');
  assert.notEqual(await authenticate(otherPage, 'password'), registered, 'revocation advances the generation');
  console.log('PASS: optional enrollment, cancellation, WebAuthn sign-in, independent password sign-in and revocation');
} finally {
  try { await browser?.close(); } finally {
    if (created) await admin(realmPath, { method: 'DELETE' });
  }
}
