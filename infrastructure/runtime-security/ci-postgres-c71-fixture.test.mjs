import assert from 'node:assert/strict';
import { test } from 'node:test';
import { selectPostgresC71Fixture } from './ci-postgres-c71-fixture.mjs';

const reference = 'ghcr.io/claidd/otziv-security@sha256:' + 'a'.repeat(64);
const acceptance = { path: 'infrastructure/runtime-security/proofs/c71-postgres/acceptance.json',
  sha256: 'b'.repeat(64) };
const activation = () => ({ schema: 'otziv-reviewed-image-activations-v1', images: [{
  component: 'postgres', reference,
  manifest: { path: 'infrastructure/runtime-security/reviewed-images-c71-postgres.json' },
  postgresC71Acceptance: acceptance, databaseTransition: { ...acceptance },
}] });
const inventory = () => [{ image: reference, references: [
  { path: 'compose.yaml', service: 'keycloak-postgres' },
  { path: 'compose.prod-local.yaml', service: 'keycloak-postgres' },
  { path: 'docker-compose.yaml', service: 'keycloak-postgres' },
] }];

test('issuer CI scans the exact activated C71 PostgreSQL digest used by every Compose file', () => {
  assert.equal(selectPostgresC71Fixture(activation(), inventory()), reference);
});

test('issuer CI refuses the replaced C69 image or an unaccepted transition', () => {
  const old = activation();
  old.images[0].manifest.path = 'infrastructure/runtime-security/reviewed-images-c69-postgres.json';
  assert.throws(() => selectPostgresC71Fixture(old, inventory()), /ci_postgres_c71_not_activated/);
  const previous = activation();
  previous.images[0].postgresC69Acceptance = { ...acceptance,
    path: 'infrastructure/runtime-security/proofs/c69-postgres/acceptance.json' };
  delete previous.images[0].postgresC71Acceptance;
  assert.throws(() => selectPostgresC71Fixture(previous, inventory()), /ci_postgres_c71_acceptance_missing/);
  const unbound = activation();
  unbound.images[0].databaseTransition.sha256 = 'c'.repeat(64);
  assert.throws(() => selectPostgresC71Fixture(unbound, inventory()), /ci_postgres_c71_transition_unbound/);
});

test('issuer CI refuses a mismatched or incomplete production Compose reference', () => {
  const wrong = inventory();
  wrong[0].image = 'ghcr.io/claidd/otziv-security@sha256:' + 'c'.repeat(64);
  assert.throws(() => selectPostgresC71Fixture(activation(), wrong), /ci_postgres_compose_activation_mismatch/);
  const incomplete = inventory();
  incomplete[0].references.pop();
  assert.throws(() => selectPostgresC71Fixture(activation(), incomplete), /ci_postgres_compose_coverage/);
});
