import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { createEvidenceReader, validateActivation, validateUnadjudicatedActivationScan } from './reviewed-image-defaults.mjs';
import { validateAlloyC77Inventory, validateCompactMonitoring } from './c76-monitoring-activation.mjs';
import { isPublishedMonitoringOverlayManifest } from './monitoring-source.mjs';

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8').replaceAll('\r\n', '\n');
const approved = JSON.parse(read('./reviewed-image-activations.json')).images;
const local = read('../../compose.prod-local.yaml');
const overlay = read('../scripts/local/compose.compact-monitoring.yml');

for (const [component, binaries] of Object.entries({
  prometheus: ['bin/prometheus', 'bin/promtool'],
  loki: ['usr/bin/loki', 'usr/bin/http-ready'],
  tempo: ['tempo', 'usr/bin/http-ready'],
})) {
  test(`local ${component} keeps the reviewed runtime and copies each executable once`, () => {
    const active = approved.find(entry => entry.component === component);
    const { reference } = JSON.parse(read(`./proofs/c72-${component}/activation-candidate.json`));
    const [image] = JSON.parse(read('../../' + active.manifest.path)).images;
    assert.equal(image.candidateBaseRef, reference);
    const path = `infrastructure/runtime-security/builds/compact-${component}`;
    const recipe = read(`../../${path}/Dockerfile`);
    assert.deepEqual(recipe.match(/^FROM .+$/gm), [`FROM ${reference} AS reviewed`, 'FROM scratch']);
    assert.ok(recipe.includes(`com.otziv.compact.source="${reference.split('@')[1]}"`));
    assert.doesNotMatch(recipe, /^(RUN|ADD)\s/im);
    assert.deepEqual(recipe.match(/^COPY .+$/gm), [
      'COPY --from=reviewed ' + binaries.map(name => '--exclude=' + name).join(' ') + ' / /',
      ...binaries.map(name => `COPY --from=reviewed /${name} /${name}`),
    ]);
    assert.ok(local.includes(`  ${component}:\n    image: ${active.reference}\n`));
    assert.ok(local.includes(`  preview-${component}:\n    profiles: ["build-local"]\n    scale: 0\n` +
      `    network_mode: none\n    build:\n      context: ./${path}\n      platforms: [linux/amd64]`));
    assert.ok(overlay.includes(`  ${component}:\n    image: otziv-prod-local-preview-${component}:latest\n    pull_policy: never`));
  });
}

for (const component of ['grafana', 'alloy']) {
  test(`compact ${component} uses its reviewed source filesystem, without its layer history`, () => {
    const active = approved.find(entry => entry.component === component);
    const { reference } = JSON.parse(read(`./proofs/c72-${component}/activation-candidate.json`));
    const manifest = JSON.parse(read('../../' + active.manifest.path));
    assert.equal(manifest.images[0].candidateBaseRef, reference);
    const recipe = read('../../' + manifest.images[0].dockerfile);
    if (component === 'alloy') {
      assert.ok(local.includes('context: ./infrastructure/runtime-security/builds/c77-local-alloy'));
      assert.equal(read('./builds/c77-local-alloy/Dockerfile').trim().split('\n').at(-1), 'FROM ' + active.reference);
      assert.ok(recipe.includes('FROM ' + reference + ' AS reviewed'));
      assert.match(recipe, /^COPY --from=reviewed --exclude=usr\/bin\/alloy --exclude=usr\/share\/otziv-build\/\* \/ \/$/m);
      assert.match(recipe, /^COPY --from=build \/src\/build\/alloy \/usr\/bin\/alloy$/m);
      for (const exporter of ['snowflake', 'cadvisor']) {
        assert.ok(recipe.includes('github.com/grafana/alloy/internal/component/prometheus/exporter/' + exporter));
      }
    } else {
      assert.deepEqual(recipe.match(/^FROM .+$/gm), [`FROM ${reference} AS reviewed`, 'FROM scratch']);
      assert.ok(recipe.includes(`com.otziv.compact.source="${reference.split('@')[1]}"`));
      assert.doesNotMatch(recipe, /^(RUN|ADD)\s/im);
      const copies = recipe.match(/^COPY .+$/gm) ?? [];
      assert.ok(copies.length > 0 && copies.every(line => line.startsWith('COPY --from=reviewed ')));
    }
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

for (const component of ['prometheus', 'loki', 'tempo']) {
  test(`C78 ${component} preserves the complete C72 inventory and runtime`, async () => {
    const current = approved.find(e => e.component === component);
    const old = JSON.parse(baseline).images.find(e => e.component === component);
    const candidate = JSON.parse(await reader(basePath + `proofs/c78-${component}/activation-candidate.json`));
    assert.deepEqual(candidate, current);
    assert.ok(isPublishedMonitoringOverlayManifest(component, current.manifest.path));
    assert.equal(isPublishedMonitoringOverlayManifest('grafana', current.manifest.path), false);
    assert.equal(await validateActivation(old, current, baseline, reader), current.reference);

    const [image] = JSON.parse(await reader(current.manifest.path)).images;
    const publication = JSON.parse(await reader(current.publication.path));
    await assert.rejects(validateCompactMonitoring({ ...image, candidateBaseRef: current.reference },
      publication, reader), /compact_base/);
    await assert.rejects(validateCompactMonitoring(image, { ...publication, manifestSet: 'c76-' + component },
      reader), /compact_component/);
    await assert.rejects(validateUnadjudicatedActivationScan(publication, current.publication.path, async path => {
      const bytes = await reader(path);
      if (path !== basePath + `proofs/c72-${component}/publication/vulnerabilities.json`) return bytes;
      const report = JSON.parse(bytes);
      report.Results.find(row => row.Type === 'gobinary').Packages.pop();
      return Buffer.from(JSON.stringify(report));
    }), /c78_package_change/);
  });
}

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

const alloy = approved.find(e => e.component === 'alloy');
const source = JSON.parse(baseline).images.find(e => e.component === 'alloy');

test('C77 Alloy replays its registry proofs and requires the full unmodified raw scan', async () => {
  const candidate = JSON.parse(await reader(basePath + 'proofs/c77-alloy/activation-candidate.json'));
  assert.deepEqual(candidate, alloy);
  assert.equal(isPublishedMonitoringOverlayManifest('alloy', alloy.manifest.path), true);
  assert.equal(await validateActivation(source, alloy, baseline, reader), alloy.reference);
  const publication = JSON.parse(await reader(alloy.publication.path));
  const checkReceipt = patch => validateUnadjudicatedActivationScan(publication, alloy.publication.path, async path => {
    const bytes = await reader(path);
    if (!path.endsWith('/vulnerabilities.adjudications.json')) return bytes;
    const receipt = JSON.parse(bytes);
    Object.assign(receipt.alloy, patch);
    return Buffer.from(JSON.stringify(receipt));
  });
  await assert.rejects(checkReceipt({ status: 'EXACT_BINARY_AFFECTED_CODE_ABSENT' }), /c77_adjudication/);
  await assert.rejects(checkReceipt({ decisions: [{}] }), /c77_decisions/);
  await assert.rejects(checkReceipt({ rawReportModified: true }), /c77_modified_scan/);
});

test('C77 rejects missing exporters, old drivers and an incomplete scan', async () => {
  const raw = JSON.parse(await reader(basePath + 'proofs/c77-alloy/publication/vulnerabilities.json'));
  const result = raw.Results.find(r => r.Target === 'usr/bin/alloy');
  const check = Packages => validateAlloyC77Inventory({ Results: [{ ...result, Packages }] });
  for (const name of ['github.com/docker/docker', 'github.com/snowflakedb/gosnowflake']) {
    assert.throws(() => check([...result.Packages, { Name: name }]), /c77_legacy_module/);
  }
  for (const name of ['github.com/grafana/snowflake-prometheus-exporter', 'github.com/snowflakedb/gosnowflake/v2',
    'github.com/grafana/cadvisor/lib', 'github.com/moby/moby/client']) {
    assert.throws(() => check(result.Packages.filter(p => p.Name !== name)), /c77_required_module/);
  }
  assert.throws(() => check([]), /c77_incomplete_inventory/);
});
