'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const {join} = require('node:path');

const recipe = readFileSync(join(__dirname, 'Dockerfile'), 'utf8').replaceAll('\r\n', '\n');

test('the observer upgrade layer is rebuilt for the 2026-12-03 Alpine fixes and refuses older packages', () => {
  // A changed refresh date invalidates the cached upgrade layer of CI and local builds.
  assert.match(recipe, /^ARG SECURITY_REFRESH=2026-12-03$/m);
  assert.ok(recipe.indexOf('ARG SECURITY_REFRESH=') < recipe.indexOf('RUN apk upgrade --no-cache'));
  const minimums = recipe.match(/for minimum in ([^;]+); do/)[1].split(' ');
  assert.deepEqual(minimums, ['busybox=1.37.0-r32', 'busybox-binsh=1.37.0-r32', 'ssl_client=1.37.0-r32',
    'libcrypto3=3.5.10-r0', 'libssl3=3.5.10-r0']);
  assert.ok(recipe.includes('test "$(apk version -t "$installed" "${minimum#*=}")" != "<" || {'));
  assert.match(recipe, / is older than \$\{minimum#\*=\}" >&2; exit 1; \}; \\\n {4}done && \\\n/);
  // The runtime still drops the package managers it does not need.
  assert.match(recipe, /rm -rf \/usr\/local\/lib\/node_modules\/npm /);
});
