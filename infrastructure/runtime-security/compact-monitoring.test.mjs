import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { createEvidenceReader, validateActivation } from './reviewed-image-defaults.mjs';
import { validateCompactMonitoring } from './c76-monitoring-activation.mjs';
import { isPublishedMonitoringOverlayManifest } from './monitoring-source.mjs';

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8').replaceAll('\r\n', '\n');
const approved = JSON.parse(read('./reviewed-image-activations.json')).images;
const local = read('../../compose.prod-local.yaml');
const overlay = read('../scripts/local/compose.compact-monitoring.yml');

for (const component of ['grafana', 'alloy']) {
  test(`compact ${component} uses its reviewed source filesystem, without its layer history`, () => {
    const active = approved.find(entry => entry.component === component);
    const { reference } = JSON.parse(read(`./proofs/c72-${component}/activation-candidate.json`));
    const manifest = JSON.parse(read(`./reviewed-images-c76-${component}.json`));
    assert.equal(manifest.images[0].candidateBaseRef, reference);
    const recipe = read(`./builds/compact-${component}/Dockerfile`);
    assert.deepEqual(recipe.match(/^FROM .+$/gm), [`FROM ${reference} AS reviewed`, 'FROM scratch']);
    assert.ok(recipe.includes(`com.otziv.compact.source="${reference.split('@')[1]}"`));
    assert.doesNotMatch(recipe, /^(RUN|ADD)\s/im);
    const copies = recipe.match(/^COPY .+$/gm) ?? [];
    assert.ok(copies.length > 0 && copies.every(line => line.startsWith('COPY --from=reviewed ')));
    assert.ok(local.includes(`  ${component}:\n    image: ${active.reference}\n`));
    assert.ok(local.includes(`  preview-${component}:\n    profiles: ["build-local"]\n    scale: 0\n`));
    assert.ok(overlay.includes(`  ${component}:\n    image: otziv-prod-local-preview-${component}:latest\n    pull_policy: never`));
  });
}

const reader = await createEvidenceReader(process.cwd());
const basePath = 'infrastructure/runtime-security/';
const baseline = await reader(basePath + 'reviewed-images.json');
const entry = approved.find(e => e.component === 'grafana');
const original = JSON.parse(baseline).images.find(e => e.component === 'grafana');

test('C76 Grafana replays its own publication, anonymous pull and fresh executable proof', async () => {
  const candidate = JSON.parse(await reader(basePath + 'proofs/c76-grafana/activation-candidate.json'));
  assert.deepEqual(candidate, entry);
  assert.equal(isPublishedMonitoringOverlayManifest('grafana', entry.manifest.path), true);
  assert.equal(await validateActivation(original, entry, baseline, reader), entry.reference);
  await assert.rejects(validateActivation(original, entry, baseline, async path => {
    const data = await reader(path);
    if (path !== basePath + 'proofs/c76-grafana/publication/vulnerabilities.adjudications.json') return data;
    return Buffer.from(JSON.stringify({ ...JSON.parse(data), binarySha256: '0'.repeat(64) }));
  }), /compact_executable/);
});

test('the compact candidate must be bound to the exact parent and its registry config', async () => {
  const [image] = JSON.parse(await reader(entry.manifest.path)).images;
  const publication = JSON.parse(await reader(entry.publication.path));
  await assert.rejects(validateCompactMonitoring({ ...image, candidateBaseRef: entry.reference },
    publication, reader), /compact_base/);
  for (const generation of ['c72', 'c76']) {
    await assert.rejects(validateCompactMonitoring(image, publication, async path =>
      path === basePath + `proofs/${generation}-grafana/publication/registry-amd64-config.json`
        ? Buffer.from('{}') : reader(path)), /compact_registry_digest/);
  }
});
