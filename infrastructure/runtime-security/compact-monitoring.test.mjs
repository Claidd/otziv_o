import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8').replaceAll('\r\n', '\n');
const approved = JSON.parse(read('./reviewed-image-activations.json')).images;
const local = read('../../compose.prod-local.yaml');
const overlay = read('../scripts/local/compose.compact-monitoring.yml');

for (const component of ['grafana', 'alloy']) {
  test(`compact ${component} uses the current reviewed filesystem, without its layer history`, () => {
    const { reference } = approved.find(entry => entry.component === component);
    const recipe = read(`./builds/compact-${component}/Dockerfile`);
    assert.deepEqual(recipe.match(/^FROM .+$/gm), [`FROM ${reference} AS reviewed`, 'FROM scratch']);
    assert.ok(recipe.includes(`com.otziv.compact.source="${reference.split('@')[1]}"`));
    assert.doesNotMatch(recipe, /^(RUN|ADD)\s/im);
    const copies = recipe.match(/^COPY .+$/gm) ?? [];
    assert.ok(copies.length > 0 && copies.every(line => line.startsWith('COPY --from=reviewed ')));
    assert.ok(local.includes(`  ${component}:\n    image: ${reference}\n`));
    assert.ok(local.includes(`  preview-${component}:\n    profiles: ["build-local"]\n    scale: 0\n`));
    assert.ok(overlay.includes(`  ${component}:\n    image: otziv-prod-local-preview-${component}:latest\n    pull_policy: never`));
  });
}
