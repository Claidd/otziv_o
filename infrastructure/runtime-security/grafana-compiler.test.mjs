import test from 'node:test';
import assert from 'node:assert/strict';
import {loadReviewedProof, selectGrafanaCompilerProofs} from './grafana-tempo-adjudication.mjs';

test('Grafana reviews bind a single reader to the target Go standard library', async () => {
  const proofs = await Promise.all(['c55', 'c71', 'c72'].map(loadReviewedProof));
  const row = {Type: 'gobinary', Target: proofs[2].review.binary.path};
  const select = (...versions) => selectGrafanaCompilerProofs({Results: [
    { ...row, Target: 'unrelated', Packages: [{Name: 'stdlib', Version: 'v1.27.5'}] },
    { ...row, Packages: versions.map(Version => ({Name: 'stdlib', Version})) }
  ]}, proofs);
  assert.deepEqual(select('v1.27.4'), proofs.slice(0, 2));
  assert.deepEqual(select('v1.27.5'), [proofs[2]]);
  assert.throws(() => select(), /compiler_ambiguous/);
  assert.throws(() => select('v1.27.4', 'v1.27.5'), /compiler_ambiguous/);
  assert.throws(() => select('v1.27.6'), /compiler_unknown/);
});
