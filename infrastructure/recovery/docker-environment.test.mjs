import test from 'node:test';
import assert from 'node:assert/strict';
import { dockerEnvironment, fixtureComposeLabels } from './docker-environment.mjs';
test('fixture Docker credentials leave argv while the real Node runner expression remains executable', () => {
  const expression = 'setInterval(()=>{},100000)';
  const result = dockerEnvironment(['create', '-e', 'MYSQL_PASSWORD=fixture=secret', 'sha256:image', 'node', '-e', expression], { PATH: '/bin' });
  assert.deepEqual(result.args, ['create', '-e', 'MYSQL_PASSWORD', 'sha256:image', 'node', '-e', expression]);
  assert.equal(result.env.MYSQL_PASSWORD, 'fixture=secret');
  assert.ok(!result.args.some(value => value.includes('fixture=secret')));
  assert.equal(result.env.PATH, '/bin');
});

test('recovery one-offs stay grouped locally and cannot be confused with the persistent app', () => {
  const local = 'otziv-prod-local';
  for (const role of ['runner', 'source-app', 'restored-pg', 'restore-tar']) {
    const labels = fixtureComposeLabels(role, local, {});
    assert.deepEqual(labels, ['--label', 'com.docker.compose.project=otziv-prod-local',
      '--label', 'com.docker.compose.oneoff=True', '--label', 'com.docker.compose.service=recovery-' + role]);
    assert.deepEqual(fixtureComposeLabels(role, '', { COMPOSE_PROJECT_NAME: local }), labels);
    assert.deepEqual(fixtureComposeLabels(role, local, { CI: 'true' }), []);
    assert.deepEqual(fixtureComposeLabels(role, '', { COMPOSE_PROJECT_NAME: 'otziv-prod' }), []);
  }
});
