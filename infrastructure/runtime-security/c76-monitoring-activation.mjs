import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';

const digest = bytes => 'sha256:' + createHash('sha256').update(bytes).digest('hex');
const roots = {
  grafana: 'sha256:7cc537a7d527c877a2deb450127fa41961b47d13cec443a78e3937d94118502a',
  alloy: 'sha256:35c84066c65a3c7fc85d2c68d61524aaabef36a431d315b9cf98620d7d311094',
};

// Preserve the C72 executable and all Linux runtime settings. BuildKit may
// reorder the environment and omit Docker's legacy Windows ArgsEscaped flag.
function runtime({ Labels, ArgsEscaped, Env, ...rest }) {
  const product = Object.fromEntries(Object.entries(Labels).filter(([name]) =>
    name.startsWith('org.opencontainers.image.')));
  return { ...rest, product, Env: [...Env].sort() };
}

export async function validateCompactMonitoring(image, publication, read) {
  const name = image.component;
  const source = roots[name];
  assert.ok(source && publication.manifestSet === 'c76-' + name, 'compact_component');
  assert.equal(image.candidateBaseRef, 'ghcr.io/claidd/otziv-security@' + source, 'compact_base');
  const dir = generation => 'infrastructure/runtime-security/proofs/' + generation + '-' + name + '/publication/';
  async function config(generation, indexDigest) {
    const load = async (file, expected) => {
      const bytes = await read(dir(generation) + file);
      assert.equal(digest(bytes), expected, 'compact_registry_digest');
      return JSON.parse(bytes);
    };
    const index = await load('registry-index.json', indexDigest);
    const layers = index.manifests.filter(m => m.platform?.os === 'linux' && m.platform.architecture === 'amd64');
    assert.equal(layers.length, 1, 'compact_amd64');
    const manifest = await load('registry-amd64-manifest.json', layers[0].digest);
    const value = await load('registry-amd64-config.json', manifest.config.digest);
    assert.equal(value.rootfs.diff_ids.length, manifest.layers.length, 'compact_rootfs');
    return { config: value.config, layers: manifest.layers.length,
      bytes: manifest.layers.reduce((total, m) => total + m.size, 0) };
  }
  const old = await config('c72', source);
  const next = await config('c76', publication.reference.split('@')[1]);
  assert.equal(next.config.Labels['com.otziv.compact.source'], source, 'compact_source');
  assert.deepEqual(runtime(next.config), runtime(old.config), 'compact_runtime');
  assert.ok(next.layers <= (name === 'grafana' ? 4 : 2) && next.bytes > 0 && next.bytes * 2 < old.bytes,
    'compact_layer_regression');
  const receipt = async generation => {
    const proof = JSON.parse(await read(dir(generation) + 'vulnerabilities.adjudications.json'));
    return name === 'alloy' ? proof.alloy : proof;
  };
  const prior = await receipt('c72'), fresh = await receipt('c76');
  assert.match(prior.binarySha256, /^[0-9a-f]{64}$/);
  assert.equal(fresh.binarySha256, prior.binarySha256, 'compact_executable');
}
