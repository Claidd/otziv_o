import assert from 'node:assert/strict';
import {dirname} from 'node:path';
import {validateC50ActivationScan} from './c50-refresh.mjs';

export const C65_PARENTS = Object.freeze({nginx: 'c61-nginx', phpmyadmin: 'c61-phpmyadmin'});
// Retain the complete accepted package inventory, with only the signed fixes replaced.
// Missing extensions or an unrelated package change fail even with a clean scan.
export async function validateC65ActivationScan(publication, publicationPath, read) {
  const parent = C65_PARENTS[publication.component];
  assert.ok(parent, 'c65_component');
  assert.equal(publication.manifestSet, 'c65-' + publication.component, 'c65_manifest');
  await validateC50ActivationScan(publication, publicationPath, read);
  const base = 'infrastructure/runtime-security/proofs/' + parent + '/publication/';
  const [previous, current] = await Promise.all([
    read(base + 'vulnerabilities.json'),
    read(dirname(publicationPath).replaceAll('\\', '/') + '/vulnerabilities.json'),
  ]);
  const inventory = bytes => JSON.parse(bytes).Results.filter(r => r.Class === 'os-pkgs')
    .flatMap(r => r.Packages || []).map(p => [p.Name, [p.Version, p.Release].filter(Boolean).join('-')]);
  const expected = inventory(previous).map(([name, version]) => [name,
    name === 'libxml2' ? '2.13.9-r5' : version]);
  assert.ok(expected.some(([name]) => name === 'libxml2'), 'c65_parent_xml');
  assert.deepEqual(inventory(current).sort(), expected.sort(), 'c65_package_inventory');
}
