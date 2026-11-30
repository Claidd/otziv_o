import assert from 'node:assert/strict';
import test from 'node:test';

// The device memory of the login theme, run with stand-in browser storage. The module only keeps
// public lookup hints; these tests pin when a hint is dropped and, as important, when it is kept.
class Storage {
  #items = new Map();
  getItem(key) { return this.#items.has(key) ? this.#items.get(key) : null; }
  setItem(key, value) { this.#items.set(key, String(value)); }
  removeItem(key) { this.#items.delete(key); }
  clear() { this.#items.clear(); }
}
globalThis.localStorage = new Storage();
globalThis.sessionStorage = new Storage();
globalThis.document = { querySelector: () => null };
const memory = await import('../themes/otziv/login/resources/js/otziv-key-memory.js');

const realm = 'fixture';
const key = 'A'.repeat(43);
const otherKey = 'B'.repeat(43);
const owner = 'dXNlci0x';
const record = 'otziv.passkey.credential.v1.' + realm;
const device = 'otziv.passkey.device.v1.' + realm;
const attempt = 'otziv.passkey.attempt.v1.' + realm;

function fresh() {
  localStorage.clear();
  sessionStorage.clear();
}

test('the note of an assertion is read once and only while it is fresh', t => {
  fresh();
  assert.equal(memory.takeAssertion(realm), '', 'no assertion was sent');
  memory.noteAssertion(realm, key);
  assert.equal(memory.takeAssertion(realm), key);
  assert.equal(memory.takeAssertion(realm), '', 'a second page must not see the note of the first');
  assert.equal(sessionStorage.getItem(attempt), null);

  // A note left by a sign-in that succeeded long ago says nothing about the page shown now.
  t.mock.timers.enable({ apis: ['Date'], now: 1_000_000 });
  memory.noteAssertion(realm, key);
  t.mock.timers.tick(121_000);
  assert.equal(memory.takeAssertion(realm), '');
  memory.noteAssertion(realm, key);
  t.mock.timers.tick(119_000);
  assert.equal(memory.takeAssertion(realm), key);
  // A clock that went back is not trusted either.
  memory.noteAssertion(realm, key);
  t.mock.timers.setTime(1_000);
  assert.equal(memory.takeAssertion(realm), '');
});

test('a malformed or foreign note is never taken for a key', () => {
  fresh();
  memory.noteAssertion(realm, 'not base64url!');
  assert.equal(sessionStorage.getItem(attempt), null, 'an invalid id is not noted');
  for (const value of ['', '.', key, key + '.', '.' + Date.now(), 'bad id.' + Date.now(), key + '.soon']) {
    sessionStorage.setItem(attempt, value);
    assert.equal(memory.takeAssertion(realm), '', JSON.stringify(value));
    assert.equal(sessionStorage.getItem(attempt), null, 'the note is always cleared');
  }
  memory.noteAssertion(realm, key);
  assert.equal(memory.takeAssertion('another-realm'), '', 'a note belongs to its realm');
  assert.equal(memory.takeAssertion(realm), key);
});

test('a refused key is forgotten together with the familiar-device mark', () => {
  fresh();
  memory.rememberDevice(realm, 'platform', key, owner, { registeredUsername: 'fixture-user' });
  assert.equal(memory.rememberedCredential(realm).id, key);
  assert.equal(memory.familiarDevice(realm), true);

  memory.forgetRefusedKey(realm, key);

  assert.equal(memory.rememberedCredential(realm), undefined);
  assert.equal(memory.familiarDevice(realm), false, 'otherwise the page would still open the system sheet by itself');
  assert.equal(localStorage.getItem(record), null);
  assert.equal(localStorage.getItem(device), null);
});

test('a device that only knew «a key exists» stops offering after a refusal', () => {
  fresh();
  memory.rememberDevice(realm, undefined, key, owner);
  assert.equal(memory.familiarDevice(realm), true);
  assert.equal(memory.rememberedCredential(realm), undefined);

  memory.forgetRefusedKey(realm, key);

  assert.equal(memory.familiarDevice(realm), false);
});

test('another key this device still remembers is left alone', () => {
  fresh();
  memory.rememberDevice(realm, 'platform', key, owner, { registeredUsername: 'fixture-user' });
  // A key of another device (a phone over a QR code) is never written into this device's memory.
  memory.rememberDevice(realm, 'cross-platform', otherKey, owner);

  memory.forgetRefusedKey(realm, otherKey);

  assert.equal(memory.rememberedCredential(realm).id, key);
  assert.equal(memory.rememberedCredential(realm).username, 'fixture-user');
  assert.equal(memory.familiarDevice(realm), true);
});

test('nothing is forgotten without a refusal, and blocked storage never throws', () => {
  fresh();
  memory.rememberDevice(realm, 'platform', key, owner, { lastRememberedUsername: 'fixture-user' });
  // A mistyped password: the page has an error but no assertion was sent before it.
  assert.equal(memory.takeAssertion(realm), '');
  memory.forgetRememberedUsername(realm);
  assert.equal(memory.rememberedCredential(realm).id, key, 'the key stays for the next visit');
  assert.equal(memory.rememberedCredential(realm).lastRememberedUsername, '');
  assert.equal(memory.familiarDevice(realm), true);

  const blocked = { getItem() { throw new Error('blocked'); }, setItem() { throw new Error('blocked'); },
    removeItem() { throw new Error('blocked'); } };
  const stores = [globalThis.localStorage, globalThis.sessionStorage];
  globalThis.localStorage = globalThis.sessionStorage = blocked;
  try {
    memory.noteAssertion(realm, key);
    assert.equal(memory.takeAssertion(realm), '');
    memory.forgetRefusedKey(realm, key);
  } finally {
    [globalThis.localStorage, globalThis.sessionStorage] = stores;
  }
  assert.equal(memory.rememberedCredential(realm).id, key);
});
