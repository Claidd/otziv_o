import assert from 'node:assert/strict';
import test from 'node:test';
import { loadTsModule } from './load-ts-module.mjs';

const { PasskeyPanel } = loadTsModule('../shared/client-common/src/passkeys.ts');
const offered = { available: true, offerDue: true, keys: [] };

function create(port) {
  const panel = new PasskeyPanel({
    status: async () => offered, month: () => '2026-11', changed() {},
    dismiss: async () => {}, authenticate: async () => {}, remove: async () => {},
    ...port
  });
  panel.account('alice');
  return panel;
}

test('a saved refusal suppresses this month and the new month is checked even within five minutes', async () => {
  let month = '2026-11';
  let dismissedMonth;
  let reads = 0;
  const panel = create({
    month: () => month,
    status: async () => { reads++; return { ...offered, offerDue: dismissedMonth !== month }; },
    dismiss: async () => { dismissedMonth = month; }
  });
  await panel.refresh();
  await panel.dismiss();
  await panel.refresh();
  assert.equal(reads, 1);
  assert.equal(panel.status.offerDue, false);
  month = '2026-12';
  await panel.refresh();
  assert.equal(panel.status.offerDue, true);
  assert.equal(reads, 2);
});

test('a stale in-flight read cannot restore an offer after dismissal or leak keys after logout', async () => {
  let resolve;
  const panel = create({ status: () => new Promise(done => { resolve = done; }) });
  panel.status = offered;
  const read = panel.refresh(true);
  await panel.dismiss();
  resolve(offered);
  await read;
  assert.equal(panel.status.offerDue, false);
  const stale = panel.refresh(true);
  panel.account('');
  resolve({ ...offered, keys: [{ id: 'old', label: 'Alice' }] });
  await stale;
  assert.equal(panel.status, null);
});

test('deletion requires confirmation again after a fresh login and is never replayed on account switch', async () => {
  let attempts = 0;
  const status = { ...offered, offerDue: false, keys: [{ id: 'id', label: 'Phone' }] };
  const panel = create({
    status: async () => status,
    remove: async () => {
      if (++attempts === 1) throw { status: 403, error: { code: 'PASSKEY_REAUTH_REQUIRED' } };
    }
  });
  await panel.refresh();
  await panel.remove('id');
  assert.equal(attempts, 0);
  panel.confirm('id');
  await panel.remove('id');
  assert.equal(panel.needsReauth, true);
  panel.returned({ subject: 'alice', completed: true, purpose: 'reauth' });
  await panel.remove('id');
  assert.equal(attempts, 1);
  panel.confirm('id');
  await panel.remove('id');
  assert.equal(attempts, 2);
  assert.equal(panel.status.keys.length, 0);
  panel.account('bob');
  panel.returned({ subject: 'alice', completed: true, purpose: 'register' });
  assert.equal(panel.expanded, false);
  assert.equal(panel.message, '');
});

test('an unsuccessful background check stays silent; failure to save a refusal leaves the offer actionable', async () => {
  const fail = async () => { throw new Error('offline'); };
  const panel = create({ status: fail, dismiss: fail });
  await panel.refresh();
  assert.equal(panel.message, '');
  panel.status = offered;
  await panel.dismiss();
  assert.equal(panel.status.offerDue, true);
  assert.match(panel.message, /сохранить отказ/);
});

test('only explicit offer cancellation for the same account saves a refusal', async () => {
  let dismissals = 0;
  const panel = create({ dismiss: async () => { dismissals++; } });
  const result = { subject: 'alice', purpose: 'register', completed: false };
  panel.returned(result);
  panel.returned({ ...result, subject: 'bob', declinedOffer: true });
  assert.equal(dismissals, 0);
  panel.returned({ ...result, declinedOffer: true });
  assert.equal(dismissals, 1);
  panel.account('bob');
  await Promise.resolve();
  assert.equal(panel.status, null);
});

test('a verified native cancellation is saved even when opening the custom tab is still resolving', async () => {
  let opened;
  let dismissals = 0;
  const panel = create({
    authenticate: () => new Promise(resolve => { opened = resolve; }),
    dismiss: async () => { dismissals++; }
  });
  const opening = panel.authenticate('register', true);
  assert.equal(panel.busy, true);
  panel.returned({ subject: 'alice', purpose: 'register', completed: false, declinedOffer: true });
  opened();
  await opening;
  assert.equal(dismissals, 1);
});
