// Test-only probe run in a child process with a shifted clock: reports what the renewed review modules
// and an unrelated clock reader see inside and outside the PostgreSQL review renewal.
const renewal = await import('../postgres-review-renewal.mjs');
const {c69ReviewOpen} = await import('../postgres-c69-adjudication.mjs');
const {quicReviewOpen} = await import('../postgres-c64-quic-extension.mjs');
const {loadPostgresProof} = await import('../postgres-c14-adjudication.mjs');
const attempt = async fn => { try { return await fn(); } catch (error) { return 'error:' + String(error.message).split('\n')[0]; } };
const probe = async () => ({
  c69: c69ReviewOpen(), quic: quicReviewOpen(),
  c14: await attempt(async () => (await loadPostgresProof()).review.validUntil),
  unrelated: new Date().toISOString(), unrelatedNow: new Date(Date.now()).toISOString(),
});
const inside = await attempt(() => renewal.withPostgresReviewRenewal(probe));
const outside = await probe();
console.log(JSON.stringify({open: renewal.postgresReviewRenewalOpen(), inside, outside}));
