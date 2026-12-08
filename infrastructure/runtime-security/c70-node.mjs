import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';

const parentReport = 'infrastructure/runtime-security/proofs/c68-node/publication/vulnerabilities.json';
const parentReportHash = 'a8af4c5840776cd5a33ca04e3a692ff7543e643e2dfbb1f1254e9299e853dce7';
const globalNpm = 'usr/local/lib/node_modules/npm/';

function packages(raw, type) {
  const results = raw.Results.filter(result => result.Type === type);
  assert.equal(results.length, 1, 'c70_package_coverage:' + type);
  assert.ok(results[0].Packages?.length, 'c70_package_coverage:' + type);
  return results[0].Packages.map(pkg => [pkg.Name, pkg.Version, pkg.Release ?? '', pkg.FilePath ?? '']).sort();
}

export async function validateC70NodeInventory(raw, read) {
  const bytes = await read(parentReport);
  assert.equal(createHash('sha256').update(bytes).digest('hex'), parentReportHash, 'c70_parent_scan');
  const parent = JSON.parse(bytes);
  const config = raw.Metadata?.ImageConfig?.config;
  assert.equal(config?.Labels?.['com.otziv.security.c70'],
    'C70: development Node runtime without global npm or npx', 'c70_node_label');
  assert.deepEqual(config.Env, parent.Metadata.ImageConfig.config.Env, 'c70_node_environment');
  assert.deepEqual(raw.Metadata.OS, parent.Metadata.OS, 'c70_distribution');
  assert.deepEqual(packages(raw, 'alpine'), packages(parent, 'alpine'), 'c70_os_packages');
  const remaining = packages(parent, 'node-pkg').filter(([, , , path]) => !path.startsWith(globalNpm));
  assert.deepEqual(packages(raw, 'node-pkg'), remaining, 'c70_global_node_packages');
}
