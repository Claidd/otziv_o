import assert from 'node:assert/strict';
import { createHash, randomBytes, randomUUID } from 'node:crypto';
import { createServer } from 'node:http';
import { chromium, expect } from '@playwright/test';
import { createAdminRequest, provision } from '../keycloak/security-generation/provision-passkeys.mjs';

// Run against a local candidate issuer. Only the disposable realm created here is changed.
const base = new URL(process.argv[2]);
assert.ok(['localhost', '127.0.0.1'].includes(base.hostname) && base.protocol === 'http:');
const issuer = base.href.replace(/\/$/, '');
const realm = 'passkey-test-' + randomUUID();
const username = 'passkey-test-user';
const alternateUsername = 'different-passkey-account';
const password = randomBytes(32).toString('base64url');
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
const callbackServer = createServer((request, response) => {
  const valid = request.method === 'GET' && request.url.split('?', 1)[0] === '/passkey-proof-callback';
  response.writeHead(valid ? 200 : 404, { 'Content-Type': 'text/plain', 'Cache-Control': 'no-store' });
  response.end(valid ? 'Callback' : 'Unknown path');
});
try {
  await new Promise((resolve, reject) => callbackServer.once('error', reject).listen(0, '127.0.0.1', resolve));
  const callback = 'http://' + base.hostname + ':' + callbackServer.address().port + '/passkey-proof-callback';
  await admin('/admin/realms', { method: 'POST', body: { realm, enabled: true, rememberMe: true, loginTheme: 'otziv' } });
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
  // Keycloak's cached gzip resources at these older paths can outlive a theme rollout,
  // even if the template changes the query string. A returning device must use the new files.
  await device.route(/\/css\/otziv-passkey-login\.css(?:\?|$)/, route =>
    route.fulfill({ contentType: 'text/css', body: '#authenticateWebAuthnButton { background: green; }' }));
  await device.route(/\/js\/otziv-(?:passkey-login|quick-login|passkey-device|device-login|device-credential)\.js(?:\?|$)/, route =>
    route.fulfill({ contentType: 'text/javascript', body: '' }));
  device.setDefaultTimeout(30_000);
  device.setDefaultNavigationTimeout(45_000);
  const page = await device.newPage();
  const javascriptDialogs = [];
  page.on('dialog', async dialog => {
    javascriptDialogs.push(dialog.type());
    await dialog.dismiss();
  });
  const cdp = await device.newCDPSession(page);
  await cdp.send('WebAuthn.enable');
  const { authenticatorId } = await cdp.send('WebAuthn.addVirtualAuthenticator', { options: {
    protocol: 'ctap2', transport: 'internal', hasResidentKey: true, hasUserVerification: true,
    isUserVerified: true, automaticPresenceSimulation: true
  } });
  let signedAssertions = 0;
  cdp.on('WebAuthn.credentialAsserted', () => signedAssertions++);
  const requestedCredentials = [];
  await page.exposeFunction('observePasskeyRequest', (ids, shownUsername) => {
    requestedCredentials.push({ ids: ids.map(bytes => Buffer.from(bytes).toString('base64url')), shownUsername });
  });

  const deviceLabel = 'Test phone';
  async function registerAfterNativeCancellation(target) {
    const header = target.locator('.otziv-passkey__top');
    await expect(header).toHaveCSS('justify-content', 'space-between');
    const standaloneLayout = await header.evaluate(element => {
      const sheets = [...document.styleSheets].filter(sheet => sheet.href && new URL(sheet.href).origin === location.origin);
      const find = file => sheets.find(sheet => new URL(sheet.href).pathname.endsWith('/css/' + file));
      const base = find('otziv-login.css');
      const registration = find('otziv-passkey-register.css');
      if (!base || !registration || registration.disabled) return null;
      // An older cached login stylesheet may contain no registration layout rules.
      const wasDisabled = base.disabled;
      try {
        base.disabled = true;
        return getComputedStyle(element).justifyContent;
      } finally { base.disabled = wasDisabled; }
    });
    assert.equal(standaloneLayout, 'space-between', 'the registration stylesheet supplies the header layout independently');
    const label = target.locator('#userLabel');
    const register = target.locator('#registerWebAuthn');
    await expect(register).toBeEnabled();
    await expect(label).toBeEditable();
    // The user started editing before the deferred registration module loaded.
    assert.equal(await label.inputValue(), await target.evaluate(() => window.selectedKeyName));
    assert.ok((await label.inputValue()).trim(), 'a device label is offered without a dialog');
    await label.fill(deviceLabel);
    const submissions = [];
    function observe(request) {
      if (request.method() !== 'POST' || !new URL(request.url()).pathname.endsWith('/login-actions/required-action')) return;
      const fields = new URLSearchParams(request.postData());
      submissions.push({label: fields.get('authenticatorLabel'), attested: Boolean(fields.get('attestationObject'))});
    }
    target.on('request', observe);
    try {
      // Let Chromium start a real WebAuthn ceremony, then cancel its pending request.
      await cdp.send('WebAuthn.setAutomaticPresenceSimulation', {authenticatorId, enabled: false});
      await target.evaluate(() => {
        if (!window.isSecureContext) throw new Error('WebAuthn requires a secure context');
        const nativeCreate = navigator.credentials.create.bind(navigator.credentials);
        navigator.credentials.create = options => {
          delete navigator.credentials.create;
          const controller = new AbortController();
          const pending = nativeCreate({...options, signal: controller.signal});
          window.cancelTestRegistration = () => controller.abort(new DOMException('Test user cancelled', 'NotAllowedError'));
          return pending;
        };
      });
      await register.click();
      await target.waitForFunction(() => typeof window.cancelTestRegistration === 'function');
      await target.evaluate(() => window.cancelTestRegistration());
      const error = target.locator('#passkey-error[role="alert"]');
      await expect(error).toBeVisible();
      assert.ok((await error.innerText()).trim(), 'cancelling the native request gives actionable feedback');
      await expect(register).toBeEnabled();
      await expect(label).toHaveValue(deviceLabel);
      assert.deepEqual(submissions, [], 'native cancellation stays on the form');
      assert.equal((await passkeys()).length, 0);
      assert.equal((await cdp.send('WebAuthn.getCredentials', {authenticatorId})).credentials.length, 0);

      await cdp.send('WebAuthn.setAutomaticPresenceSimulation', {authenticatorId, enabled: true});
      // An unsupported authenticator can also fail before an attestation exists.
      const cancelledMessage = await error.innerText();
      await target.evaluate(() => {
        navigator.credentials.create = () => {
          delete navigator.credentials.create;
          return Promise.reject(new DOMException('Unsupported test authenticator', 'NotSupportedError'));
        };
      });
      await register.click();
      await expect(error).toBeVisible();
      await expect(error).not.toHaveText(cancelledMessage);
      assert.ok((await error.innerText()).trim(), 'the authenticator error is visible');
      await expect(register).toBeEnabled();
      assert.deepEqual(submissions, [], 'device errors do not submit an incomplete credential');
      await expect(label).toHaveValue(deviceLabel);

      // Android can report that the tab is visible before the native result is delivered.
      await target.evaluate(() => {
        const nativeCreate = navigator.credentials.create.bind(navigator.credentials);
        navigator.credentials.create = options => {
          delete navigator.credentials.create;
          const pending = nativeCreate(options);
          document.dispatchEvent(new Event('visibilitychange'));
          return pending;
        };
      });
      // Repeated presses must create and submit only one credential.
      await Promise.all([
        target.waitForURL(url => url.origin + url.pathname === callback, {waitUntil: 'commit'}),
        register.dblclick()
      ]);
      assert.deepEqual(submissions, [{label: deviceLabel, attested: true}]);
      assert.deepEqual(javascriptDialogs, [], 'registration must complete without a JavaScript dialog');
      assert.equal((await cdp.send('WebAuthn.getCredentials', {authenticatorId})).credentials.length, 1);
    } finally {
      target.off('request', observe);
    }
  }

  async function authenticate(target, method, clientId = clientIds[0], registration, rememberUsername = false) {
    const stage = registration || method;
    console.log('Checking ' + stage + ' with ' + clientId);
    const context = target.context();
    // Both apps begin enrollment from an existing SSO session.
    if (!registration) {
      const remembered = rememberUsername
        ? (await context.cookies(oidc + '/auth')).filter(cookie => cookie.name === 'KEYCLOAK_REMEMBER_ME') : [];
      if (rememberUsername) assert.equal(remembered.length, 1, 'Keycloak issued a remembered-username cookie');
      await context.clearCookies();
      if (rememberUsername) await context.addCookies(remembered);
    }
    const state = randomUUID();
    const verifier = randomBytes(32).toString('base64url');
    const query = new URLSearchParams({ client_id: clientId, scope: 'openid', response_type: 'code', state,
      redirect_uri: callback, code_challenge_method: 'S256', code_challenge: createHash('sha256').update(verifier).digest('base64url') });
    const differentLoginHint = method === 'different-login-hint';
    if (differentLoginHint) query.set('login_hint', alternateUsername);
    if (registration) {
      query.set('kc_action', 'webauthn-register-passwordless');
      if (registration !== 'unconfirmed') {
        query.set('prompt', 'login');
        query.set('max_age', '0');
      }
    }
    if (registration === 'register') {
      await target.addInitScript(() => {
        const observer = new MutationObserver(() => {
          const field = document.querySelector('#register #userLabel');
          if (!field) return;
          observer.disconnect();
          field.focus();
          field.select();
          window.selectedKeyName = field.value;
        });
        observer.observe(document, { childList: true, subtree: true });
      });
    }
    const cancelToPassword = method === 'cancel-to-password';
    const forgottenKey = method === 'forgotten-key';
    const passwordLogin = method === 'password' || cancelToPassword || differentLoginHint || forgottenKey;
    if (method !== 'password') {
      await target.addInitScript(({ state, issuerOrigin, method, realm }) => {
        if (location.origin !== issuerOrigin || new URLSearchParams(location.search).get('state') !== state) return;
        if (method === 'legacy-passkey') localStorage.setItem('otziv.passkey.device.v1.' + realm, '1');
        const get = navigator.credentials.get.bind(navigator.credentials);
        window.modalAttempts = 0;
        navigator.credentials.get = async options => {
          if (options.mediation === 'conditional') return get(options);
          window.modalAttempts++;
          const ids = (options.publicKey.allowCredentials || []).map(key => Array.from(new Uint8Array(key.id)));
          void window.observePasskeyRequest(ids, document.getElementById('username')?.value);
          if (method === 'different-login-hint' || method === 'cancel-to-password' ||
              (method === 'manual-after-cancel' && window.modalAttempts === 1)) {
            throw new DOMException('User dismissed the sheet', 'NotAllowedError');
          }
          const credential = await get(options);
          // Some authenticators omit the optional user handle when a single ID is requested.
          // Keep the actual assertion, challenge, signature and credential ID from Chromium.
          if (method === 'auto-without-handle') Object.defineProperty(credential.response, 'userHandle', { value: null });
          return credential;
        };
      }, { state, issuerOrigin: base.origin, method, realm });
    }
    // The known-device assertion can finish before DOMContentLoaded.
    const countBeforeNavigation = signedAssertions;
    const signedResponse = passwordLogin ? null : target.waitForResponse(r =>
      r.request().method() === 'POST' && new URL(r.url()).pathname.includes('/login-actions/authenticate') &&
      !!new URLSearchParams(r.request().postData()).get('signature')).catch(error => error);
    const login = await target.goto(oidc + '/auth?' + query, { waitUntil: 'domcontentloaded' });
    assert.ok(login.ok(), stage + ' login page status ' + login.status());
    if (registration === 'unconfirmed') {
      // With a very recent SSO cookie Keycloak may delegate immediately to the
      // required action. It must reject enrollment without a verified password.
      const landed = new URL(target.url());
      if (landed.origin + landed.pathname === callback) {
        assert.equal(landed.searchParams.get('state'), state);
        assert.ok(landed.searchParams.get('error') || ['error', 'cancelled'].includes(landed.searchParams.get('kc_action_status')),
          'enrollment without a fresh password must be rejected');
      } else {
        await target.locator('#password').waitFor();
        assert.equal(await target.locator('#registerWebAuthn').count(), 0);
        assert.equal(await target.locator('#authenticateWebAuthnButton').count(), 0);
      }
      assert.equal((await passkeys()).length, 0);
      return;
    }
    if (passwordLogin) {
      await target.locator('#password').waitFor();
      if (registration) assert.equal(await target.locator('#authenticateWebAuthnButton').count(), 0);
      if (cancelToPassword) {
        await target.waitForFunction(() => window.modalAttempts === 1);
        await expect(target.locator('#password')).toBeEditable();
      }
      if (differentLoginHint) {
        await expect(target.locator('#authenticateWebAuthnButton')).toBeEnabled();
        await expect(target.locator('#username')).toHaveValue(alternateUsername);
      }
      if (forgottenKey) {
        // The page still offers a key by hand, and has opened no system sheet by itself.
        await expect(target.locator('#authenticateWebAuthnButton')).toBeEnabled();
        assert.equal(await target.evaluate(() => window.modalAttempts), 0, 'a refused key must not be requested again');
      }
      if (await target.locator('#username').isVisible()) await target.locator('#username').fill(username);
      await target.locator('#password').fill(password);
      if (cancelToPassword) {
        assert.equal(await target.evaluate(() => window.modalAttempts), 1, 'typing a password must not reopen the sheet');
        await target.locator('#password').press('Enter');
      } else {
        await target.locator('#kc-login').click();
      }
    } else {
      if (method === 'manual-after-cancel') await target.waitForFunction(() => window.modalAttempts === 1);
      if (method === 'manual-after-cancel' || method === 'manual-passkey' || method === 'keyboard-passkey') {
        const button = target.locator('#authenticateWebAuthnButton');
        await expect(button).toBeVisible();
        await expect(button).toHaveAttribute('type', 'button');
        const box = await button.boundingBox();
        const passwordBox = await target.locator('#password').boundingBox();
        const optionsBottom = await target.locator('.otziv-login__options').evaluate(el => el.getBoundingClientRect().bottom);
        const submitBox = await target.locator('#kc-login').boundingBox();
        assert.ok(box.height >= 44 && passwordBox.y + passwordBox.height <= box.y && optionsBottom <= box.y && box.y + box.height <= submitBox.y,
          'the fast-login button follows the password options and sits above the password submit button');
        await expect(button).toHaveCSS('background-image', /linear-gradient\(/);
        const captions = button.locator('.otziv-passkey-login__caption > *');
        await expect(captions).toHaveCount(2);
        const center = box.x + box.width / 2;
        for (const caption of await captions.all()) {
          await expect(caption).toHaveCSS('color', 'rgb(255, 255, 255)');
          const textCenter = await caption.evaluate(element => {
            const range = document.createRange();
            range.selectNodeContents(element);
            const rect = range.getBoundingClientRect();
            return rect.x + rect.width / 2;
          });
          assert.ok(Math.abs(textCenter - center) <= 2, 'each caption is centered across the whole button');
        }
        // The editable login hint can differ from the person picked in the system account chooser.
        if (method === 'manual-passkey') await target.locator('#username').fill(alternateUsername);
        if (method === 'keyboard-passkey') await button.press('Enter');
        else await button.click();
      }
      const submitted = await signedResponse;
      if (submitted instanceof Error) throw submitted;
      await expect.poll(() => signedAssertions).toBe(countBeforeNavigation + 1);
      if (method === 'revoked-passkey') {
        const status = submitted.status();
        assert.ok([200,400,401,403].includes(status), 'revoked assertion response status ' + status);
        await submitted.finished();
        assert.notEqual(new URL(target.url()).pathname, new URL(callback).pathname);
        // The login form answers with an error, and this device forgets the key the issuer refused.
        await target.locator('#webauth[data-has-error="true"]').waitFor({ state: 'attached' });
        await expect.poll(() => target.evaluate(realm => [
          localStorage.getItem('otziv.passkey.credential.v1.' + realm),
          localStorage.getItem('otziv.passkey.device.v1.' + realm),
          sessionStorage.getItem('otziv.passkey.attempt.v1.' + realm)
        ], realm)).toEqual([null, null, null]);
        await expect(target.locator('#password')).toBeEditable();
        return;
      }
    }
    if (registration === 'cancel') await target.locator('#cancelWebAuthnAIA').click();
    if (registration === 'register') await registerAfterNativeCancellation(target);
    try {
      await target.waitForURL(url => url.origin + url.pathname === callback, { waitUntil: 'commit' });
    } catch (error) {
      // Never log callback query parameters, form inputs or WebAuthn responses.
      const controls = await target.locator('button[id], input[type=submit][id], [role=alert][id]')
        .evaluateAll(elements => elements.map(element => element.id));
      throw new Error(stage + ' did not return from ' + new URL(target.url()).pathname
        + '; visible form controls: ' + controls.join(','), { cause: error });
    }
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
  await authenticate(page, 'password', clientIds[0], 'unconfirmed');
  await authenticate(page, 'password', clientIds[0], 'cancel');
  assert.equal((await passkeys()).length, 0);
  assert.equal(await authenticate(page, 'password'), before);
  await authenticate(page, 'password', clientIds[0], 'register');
  const keys = await passkeys();
  assert.equal(keys.length, 1);
  assert.equal(keys[0].userLabel, deviceLabel);
  const deviceKeys = (await cdp.send('WebAuthn.getCredentials', { authenticatorId })).credentials;
  const registeredId = Buffer.from(deviceKeys[0].credentialId, 'base64').toString('base64url');
  async function checkRequests(method, expectedIds, clientId = clientIds[0], rememberUsername = false) {
    requestedCredentials.length = 0;
    const generation = await authenticate(page, method, clientId, undefined, rememberUsername);
    assert.deepEqual(requestedCredentials.map(request => request.ids), expectedIds, method + ' must send the expected WebAuthn credential IDs');
    if (rememberUsername) {
      const expectedName = method === 'different-login-hint' ? alternateUsername : username;
      for (const request of requestedCredentials) assert.equal(request.shownUsername, expectedName, 'the issuer prefilled the login form');
    }
    return generation;
  }
  const targeted = [registeredId];
  const registered = await checkRequests('auto-without-handle', [targeted], clientIds[1]);
  assert.notEqual(registered, before, 'enrollment invalidates the old generation');
  assert.equal(await checkRequests('different-login-hint', []), registered, 'a conflicting known account name keeps the password form available');
  assert.equal(await checkRequests('cancel-to-password', [targeted]), registered, 'dismissing the system sheet permits password login');
  assert.equal(await checkRequests('manual-after-cancel', [targeted, []]), registered, 'manual login still offers all accounts');
  // Previously enrolled devices remember only that a key exists. Their first assertion supplies its ID.
  await cdp.send('Storage.clearDataForOrigin', {origin:base.origin, storageTypes:'local_storage'});
  assert.equal(await checkRequests('legacy-passkey', [[]]), registered);
  assert.equal(await checkRequests('auto-without-handle', [targeted]), registered);
  // Keep the genuine username cookie from a password sign-in, removing every SSO cookie.
  // The old device flag has no credential ID. One discovery assertion should migrate this device.
  await cdp.send('Storage.clearDataForOrigin', {origin:base.origin, storageTypes:'local_storage'});
  assert.equal(await authenticate(page, 'password'), registered);
  assert.equal(await checkRequests('legacy-passkey', [[]], clientIds[1], true), registered);
  assert.equal(await checkRequests('auto-without-handle', [targeted], clientIds[0], true), registered);
  assert.equal(await checkRequests('auto-passkey', [targeted], clientIds[1], true), registered);
  assert.equal(await checkRequests('different-login-hint', [[]], clientIds[1], true), registered);
  await cdp.send('Storage.clearDataForOrigin', {origin:base.origin, storageTypes:'local_storage'});
  assert.equal(await checkRequests('manual-passkey', [[]]), registered);
  assert.equal(await checkRequests('different-login-hint', [[]]), registered, 'an unverified name still offers the full account chooser');
  assert.equal(await checkRequests('auto-passkey', [targeted]), registered, 'using an existing key enables targeted sign-in next time');
  await cdp.send('Storage.clearDataForOrigin', {origin:base.origin, storageTypes:'local_storage'});
  assert.equal(await checkRequests('keyboard-passkey', [[]]), registered);
  const otherDevice = await browser.newContext();
  otherDevice.setDefaultTimeout(30_000);
  otherDevice.setDefaultNavigationTimeout(45_000);
  const otherPage = await otherDevice.newPage();
  assert.equal(await authenticate(otherPage, 'password'), registered, 'another browser needs only the password');
  await admin(credentialsPath + '/' + encodeURIComponent(keys[0].id), { method: 'DELETE' });
  assert.equal((await passkeys()).length, 0);
  assert.equal((await cdp.send('WebAuthn.getCredentials', { authenticatorId })).credentials.length, 1);
  const sessions = async () => (await admin(realmPath + '/users/' + encodeURIComponent(user.id) + '/sessions')).map(s=>s.id).sort();
  const previousSessions = await sessions();
  await checkRequests('revoked-passkey', [targeted], clientIds[1]);
  assert.deepEqual(await sessions(), previousSessions, 'a removed key must not start a session');
  // The device still holds the removed key, yet the next visits open no system sheet: the page
  // stopped offering it and the password signs in.
  await checkRequests('forgotten-key', []);
  await checkRequests('forgotten-key', [], clientIds[1]);
  assert.notEqual(await authenticate(otherPage, 'password'), registered, 'revocation advances the generation');
  for (const passkeys of [true, false, true]) {
    console.log('Checking realm configuration ' + (passkeys ? 'enabled' : 'disabled'));
    const config = { clientIds, passkeys };
    const checked = await provision(admin, realm, config);
    await provision(admin, realm, { ...config, apply:true, expectedPlanHash:checked.planHash });
    assert.equal((await admin(realmPath)).webAuthnPolicyPasswordlessPasskeysEnabled, passkeys);
    assert.equal((await admin(realmPath + '/authentication/required-actions/webauthn-register-passwordless')).enabled, passkeys);
    for (const client of (await admin(realmPath + '/clients')).filter(row => clientIds.includes(row.clientId))) {
      const models = await admin(realmPath + '/clients/' + client.id + '/protocol-mappers/models');
      assert.equal(models.filter(row => row.protocolMapper === 'otziv-passkey-readiness').length, passkeys ? 1 : 0);
    }
  }
  console.log('PASS: native cancellation and retry, single attested submission without a JS dialog, saved device label, WebAuthn login, password fallback, revocation, a refused key no longer offered and reversible provisioning');
} finally {
  try { await browser?.close(); } finally {
    try {
      if (created) await admin(realmPath, { method: 'DELETE' });
    } finally {
      callbackServer.close();
    }
  }
}
