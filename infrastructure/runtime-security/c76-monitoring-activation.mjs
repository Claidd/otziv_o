import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';

const digest = bytes => 'sha256:' + createHash('sha256').update(bytes).digest('hex');
const c78Roots = {
  prometheus: 'sha256:180ed836e007086b4a368571b1312ed1ac503dc638a9c230d09b6d8f51f85681',
  loki: 'sha256:84a800603bb06f66834f0a340ec396a5e646703f8894a9604a787f5b1a0031bc',
  tempo: 'sha256:f71147941ccbd585408a45c96ca9000aa3547321a220cc7ace8ab32047653c9c',
};
export function isCompactC78(name, set) {
  return Object.hasOwn(c78Roots, name) && set === 'c78-' + name;
}

const roots = {
  grafana: 'sha256:7cc537a7d527c877a2deb450127fa41961b47d13cec443a78e3937d94118502a',
  alloy: 'sha256:35c84066c65a3c7fc85d2c68d61524aaabef36a431d315b9cf98620d7d311094',
};

// Preserve the C72 Linux runtime settings. BuildKit may
// reorder the environment and omit Docker's legacy Windows ArgsEscaped flag.
function runtime({ Labels, ArgsEscaped, Env, ...rest }) {
  const product = Object.fromEntries(Object.entries(Labels).filter(([name]) =>
    name.startsWith('org.opencontainers.image.')));
  return { ...rest, product, Env: [...Env].sort() };
}

export async function validateCompactMonitoring(image, publication, read) {
  const name = image.component;
  const c78 = isCompactC78(name, publication.manifestSet);
  const source = c78 ? c78Roots[name] : roots[name];
  const rebuild = name === 'alloy' && publication.manifestSet === 'c77-alloy';
  assert.ok(source && (c78 || rebuild || publication.manifestSet === 'c76-' + name), 'compact_component');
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
  const next = await config(c78 ? 'c78' : rebuild ? 'c77' : 'c76', publication.reference.split('@')[1]);
  assert.equal(next.config.Labels['com.otziv.compact.source'], source, 'compact_source');
  const expected = runtime(old.config);
  if (rebuild) {
    const key = 'org.opencontainers.image.version';
    assert.equal(expected.product[key], '1.19.2-otziv.4', 'compact_parent_version');
    assert.equal(image.version, '1.19.2-otziv.5', 'compact_rebuild_version');
    expected.product[key] = image.version;
    // C72 leaves Docker's implicit root directory unset. C77 records it explicitly.
    assert.equal(expected.WorkingDir, undefined, 'compact_parent_workdir');
    expected.WorkingDir = '/';
    assert.equal(next.config.Labels['com.otziv.security.proof'], undefined, 'compact_stale_proof');
  }
  assert.deepEqual(runtime(next.config), expected, 'compact_runtime');
  const limit = ['grafana', 'prometheus'].includes(name) ? 4 : (rebuild || c78 ? 3 : 2);
  assert.ok(next.layers <= limit && next.bytes > 0 && next.bytes * 2 < old.bytes,
    'compact_layer_regression');
  // C77 and C78 require raw scans without binary-specific exceptions.
  if (rebuild || c78) return;
  const receipt = async generation => {
    const proof = JSON.parse(await read(dir(generation) + 'vulnerabilities.adjudications.json'));
    return name === 'alloy' ? proof.alloy : proof;
  };
  const prior = await receipt('c72'), fresh = await receipt('c76');
  assert.match(prior.binarySha256, /^[0-9a-f]{64}$/);
  assert.equal(fresh.binarySha256, prior.binarySha256, 'compact_executable');
}

export function validateAlloyC77Inventory(raw) {
  const binaries = raw.Results.filter(row => row.Type === 'gobinary');
  assert.deepEqual(binaries.map(row => row.Target), ['usr/bin/alloy'], 'c77_binary');
  const packages = binaries[0].Packages;
  assert.ok(packages.length > 900, 'c77_incomplete_inventory');
  const cadvisor = 'v0.0.0-20260914142459-6f984a063abc';
  for (const [name, version] of Object.entries({
    stdlib: 'v1.27.5',
    'golang.org/x/net': 'v0.64.0',
    'github.com/burningalchemist/sql_exporter': 'v0.0.0-20260312184457-9bf25f71582f',
    'github.com/gabriel-vasile/mimetype': 'v1.4.17',
    'github.com/grafana/snowflake-prometheus-exporter': 'v0.0.0-20261007132928-5be547ff96d8',
    'github.com/snowflakedb/gosnowflake/v2': 'v2.2.0',
    'github.com/grafana/cadvisor': cadvisor,
    'github.com/grafana/cadvisor/lib': cadvisor,
    'github.com/moby/moby/client': 'v0.5.1',
  })) {
    const versions = packages.filter(pkg => pkg.Name === name).map(pkg => pkg.Version);
    assert.deepEqual(versions, [version], 'c77_required_module_' + name);
  }
  for (const name of ['github.com/snowflakedb/gosnowflake', 'github.com/docker/docker']) {
    assert.ok(!packages.some(pkg => pkg.Name === name), 'c77_legacy_module_' + name);
  }
}
