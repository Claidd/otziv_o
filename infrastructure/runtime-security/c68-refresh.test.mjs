import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { createHash } from 'node:crypto';
import { gunzipSync } from 'node:zlib';
import { C68_COMPONENTS, C68_PACKAGES, C68_PARENTS, validateC68ActivationScan } from './c68-refresh.mjs';
import { reviewedImageSetForComponent, validateReviewedImageSet } from './reviewed-image-sets.mjs';
import { validateGrafanaC43ActivationScan } from './reviewed-image-defaults.mjs';
import { adjudicateOpenfgaRisk } from './grafana-openfga-acceptance.mjs';
import { adjudicateOwnerAcceptances, C68_OVERLAY_LABEL } from './owner-risk-acceptances.mjs';
import { summarizeReport, TRIVY_IMAGE } from './scan.mjs';
import { combinedScanSummary } from './scan-verdict.mjs';

const read = path => readFile(new URL('../../' + path, import.meta.url));
const hash = bytes => createHash('sha256').update(bytes).digest('hex');
const PREFIX = 'infrastructure/runtime-security/';
const during = new Date('2026-12-04T00:00:00Z');
const activations = JSON.parse(await read(PREFIX + 'reviewed-image-activations.json'));
const workflow = (await read('.github/workflows/quality-gates.yml')).toString();
const openfgaReport = JSON.parse(gunzipSync(await read(PREFIX + 'adjudications/grafana-openfga-c55/scan-report.json.gz')));
const nodeReport = JSON.parse(gunzipSync(await read(PREFIX + 'adjudications/owner-acceptances-c68/node-scan-report.json.gz')));

const osOf = raw => raw.Results.find(result => result.Class === 'os-pkgs');

// A C68 publication of the component, derived from its parent publication with only the C68 packages replaced.
async function fixture(component) {
  const folder = PREFIX + 'proofs/' + C68_PARENTS[component] + '/publication/';
  const publication = JSON.parse(await read(folder + 'publication.json'));
  const raw = JSON.parse(await read(folder + 'vulnerabilities.json'));
  const receipt = JSON.parse(await read(folder + 'vulnerabilities.adjudications.json'));
  publication.manifestSet = 'c68-' + component;
  raw.Metadata.ImageConfig.config.Labels = { ...raw.Metadata.ImageConfig.config.Labels,
    [C68_OVERLAY_LABEL.name]: C68_OVERLAY_LABEL.value };
  for (const pkg of osOf(raw).Packages) if (C68_PACKAGES[component][pkg.Name]) {
    pkg.Version = C68_PACKAGES[component][pkg.Name];
    delete pkg.Release;
  }
  const current = PREFIX + 'proofs/c68-' + component + '/publication/';
  const seal = async () => {
    const bytes = Buffer.from(JSON.stringify(raw));
    receipt.rawReportSha256 = hash(bytes);
    for (const key of ['openfga', 'owner']) if (fixture.acceptance?.[key]) receipt[key] = await fixture.acceptance[key](raw, bytes, receipt);
    publication.security = { ...combinedScanSummary(summarizeReport(raw), { grafana: receipt, alloy: receipt.alloy,
      openfga: receipt.openfga ?? null, owner: receipt.owner ?? null }), scannerImage: TRIVY_IMAGE };
    return bytes;
  };
  const reader = bytes => path => path === current + 'vulnerabilities.json' ? bytes
    : path === current + 'vulnerabilities.adjudications.json' ? Buffer.from(JSON.stringify(receipt)) : read(path);
  // afterSeal changes the receipt only after the publication summary was recorded, like a tampered proof.
  const validate = async afterSeal => {
    const bytes = await seal();
    afterSeal?.(receipt);
    return validateC68ActivationScan(publication, current + 'publication.json', reader(bytes));
  };
  const validateGrafana = async () =>
    validateGrafanaC43ActivationScan(publication, current + 'publication.json', reader(await seal()), 'c68');
  return { raw, receipt, publication, validate, validateGrafana, os: osOf(raw) };
}
fixture.acceptance = null;

function recipeVersions(recipe, name) {
  return [...recipe.matchAll(new RegExp(`apk --no-network info -v -e ${name} \\| grep -Fx '${name}-([^']+)';`, 'g'))]
    .map(match => match[1]);
}

for (const component of C68_COMPONENTS) {
  test(`C68 ${component} recipe overlays only the official packages on its reviewed base image`, async () => {
    const baseline = await read(PREFIX + 'reviewed-images.json');
    const path = PREFIX + `reviewed-images-c68-${component}.json`;
    const image = validateReviewedImageSet(`c68-${component}`, await read(path), baseline).images[0];
    assert.equal(reviewedImageSetForComponent(component, path).name, `c68-${component}`);
    const parentFolder = PREFIX + 'proofs/' + C68_PARENTS[component] + '/publication/';
    const parent = JSON.parse(await read(parentFolder + 'publication.json'));
    let current = activations.images.find(entry => entry.component === component);
    // Replay each successor back to the originally accepted C68 base.
    if (current.manifest.path === PREFIX + `reviewed-images-c76-${component}.json`) {
      assert.equal(component, 'grafana');
      const successor = JSON.parse(await read(current.manifest.path)).images[0];
      assert.deepEqual(current, JSON.parse(await read(PREFIX + `proofs/c76-${component}/activation-candidate.json`)));
      current = JSON.parse(await read(PREFIX + `proofs/c72-${component}/activation-candidate.json`));
      assert.equal(successor.candidateBaseRef, current.reference);
    }
    if (current.manifest.path === PREFIX + `reviewed-images-c75-${component}.json`) {
      assert.ok(['phpmyadmin','certbot'].includes(component));
      const successor = JSON.parse(await read(current.manifest.path)).images[0];
      assert.deepEqual(current, JSON.parse(await read(PREFIX + `proofs/c75-${component}/activation-candidate.json`)));
      current = JSON.parse(await read(PREFIX + `proofs/c72-${component}/activation-candidate.json`));
      assert.equal(successor.candidateBaseRef, current.reference);
    }
    if (current.manifest.path === PREFIX + `reviewed-images-c72-${component}.json`) {
      const successor = JSON.parse(await read(current.manifest.path)).images[0];
      assert.deepEqual(current, JSON.parse(await read(PREFIX + `proofs/c72-${component}/activation-candidate.json`)));
      const generation = component === 'node' ? 'c70'
        : ['phpmyadmin', 'minio', 'mc', 'grafana'].includes(component) ? 'c71' : 'c68';
      current = JSON.parse(await read(PREFIX + `proofs/${generation}-${component}/activation-candidate.json`));
      assert.equal(successor.candidateBaseRef, current.reference);
    }
    const active = JSON.parse(await read(PREFIX + `proofs/c68-${component}/activation-candidate.json`));
    if (['phpmyadmin', 'minio', 'mc', 'grafana'].includes(component) &&
        current.manifest.path === PREFIX + `reviewed-images-c71-${component}.json`) {
      const successor = JSON.parse(await read(current.manifest.path)).images[0];
      assert.equal(successor.candidateBaseRef, active.reference);
      assert.equal(current.reference, JSON.parse(await read(PREFIX + `proofs/c71-${component}/publication/publication.json`)).reference);
    } else if (component !== 'node') {
      assert.equal(current.manifest.path, path);
      assert.equal(current.reference, active.reference);
    }
    assert.equal(parent.reference, image.candidateBaseRef);
    assert.equal(active.manifest.path, path);
    const published = JSON.parse(await read(PREFIX + `proofs/c68-${component}/publication/publication.json`));
    assert.equal(active.reference, published.reference);
    assert.equal(published.manifestSet, `c68-${component}`);
    const previous = JSON.parse(await read(PREFIX + `reviewed-images-${C68_PARENTS[component]}.json`)).images[0];
    assert.equal(image.sourceBeforeRef, previous.sourceBeforeRef);
    assert.deepEqual(image.defaultReferencesBefore, previous.defaultReferencesBefore);
    assert.deepEqual(image.buildArgs, {});
    assert.equal(image.context, PREFIX + `builds/c68-${component}`);
    const recipe = (await read(image.dockerfile)).toString().replaceAll('\r\n', '\n');
    assert.equal(hash(recipe), image.dockerfileSha256);
    assert.deepEqual(recipe.match(/^FROM .+$/gm), ['FROM ' + image.candidateBaseRef]);
    assert.equal(recipe.match(/^(COPY|ADD|ARG|ENV|ENTRYPOINT|CMD|WORKDIR|SHELL) /gm), null);
    // Grafana runs as its own user; the recipe switches to root only to install and returns to that user.
    assert.deepEqual(recipe.match(/^USER .+$/gm), component === 'grafana' ? ['USER 0', 'USER 472'] : null);
    const branch = component === 'certbot' ? 'v3.23' : 'v3.24';
    const packages = C68_PACKAGES[component];
    const installs = recipe.match(/apk add [^;]+;/g);
    assert.equal(installs.length, 1);
    assert.equal(installs[0].replace(/\\\n\s*/g, ''), 'apk add --no-cache --repositories-file /dev/null --repository ' +
      `https://dl-cdn.alpinelinux.org/alpine/${branch}/main ` +
      Object.entries(packages).map(([name, version]) => `${name}=${version}`).join(' ') + ';');
    assert.equal(recipe.match(/apk (upgrade|del|fix)|--allow-untrusted|curl |wget /g), null);
    // The recipe refuses a parent other than the accepted one and proves the fixed versions afterwards.
    const accepted = Object.fromEntries(osOf(JSON.parse(await read(parentFolder + 'vulnerabilities.json'))).Packages
      .map(pkg => [pkg.Name, [pkg.Version, pkg.Release].filter(Boolean).join('-')]));
    for (const [name, version] of Object.entries(packages))
      assert.deepEqual(recipeVersions(recipe, name), [accepted[name], version], name);
    const excluded = `grep -Ev '^(${Object.keys(packages).join('|')})-[0-9]'`;
    assert.equal(recipe.split(excluded).length, 3);
    for (const step of ['cmp /tmp/c68.packages.before /tmp/c68.packages.after;', 'cmp /tmp/c68.payload.before /tmp/c68.payload.after;',
      'inventory > /tmp/c68.payload.before;', 'inventory > /tmp/c68.payload.after;'])
      assert.equal(recipe.split(step).length, 2, step);
    assert.ok(recipe.trimEnd().endsWith(`LABEL ${C68_OVERLAY_LABEL.name}="${C68_OVERLAY_LABEL.value}"`));
    assert.match(workflow, new RegExp(`^ {10}- c68-${component}\\r?$`, 'm'));
  });

  test(`C68 ${component} publication passes the exact activation scan`, async () => {
    await (await fixture(component)).validate();
  });

  test(`C68 ${component} published digest passes the exact activation scan`, async () => {
    const folder = PREFIX + `proofs/c68-${component}/publication/`;
    const publication = JSON.parse(await read(folder + 'publication.json'));
    await validateC68ActivationScan(publication, folder + 'publication.json', read);
    if (component === 'grafana') await validateGrafanaC43ActivationScan(publication, folder + 'publication.json', read, 'c68');
  });

  test(`C68 ${component} rejects the old busybox or OpenSSL even with a clean scanner result`, async () => {
    for (const name of ['busybox', 'libssl3']) {
      const f = await fixture(component);
      f.os.Packages.find(pkg => pkg.Name === name).Version = name === 'busybox' ? '1.37.0-r30' : '3.5.8-r0';
      await assert.rejects(f.validate(), /c68_package_inventory/, name);
    }
  });

  test(`C68 ${component} rejects a missing package, an unrelated upgrade and a changed Alpine release`, async () => {
    const f = await fixture(component);
    f.os.Packages.splice(f.os.Packages.findIndex(pkg => !C68_PACKAGES[component][pkg.Name]), 1);
    await assert.rejects(f.validate(), /c68_package_inventory/);
    const g = await fixture(component);
    g.os.Packages.find(pkg => pkg.Name === 'musl').Version = '9.9.9-r0';
    await assert.rejects(g.validate(), /c68_package_inventory/);
    const h = await fixture(component);
    h.raw.Metadata.OS.Name = '3.25.0';
    await assert.rejects(h.validate(), /c68_alpine_release/);
  });

  test(`C68 ${component} rejects a new high finding, a missing label and a foreign acceptance`, async () => {
    const f = await fixture(component);
    f.os.Vulnerabilities = [...(f.os.Vulnerabilities || []), { VulnerabilityID: 'CVE-2099-1234', Severity: 'HIGH', FixedVersion: '2' }];
    await assert.rejects(f.validate(), /c68_raw_findings/);
    const g = await fixture(component);
    delete g.raw.Metadata.ImageConfig.config.Labels[C68_OVERLAY_LABEL.name];
    await assert.rejects(g.validate(), /c68_label/);
    const foreign = component === 'node' ? 'openfga' : 'owner';
    const h = await fixture(component);
    await assert.rejects(h.validate(receipt => { receipt[foreign] = { status: 'OWNER_RISK_ACCEPTED_UNREACHABLE', decisions: [] }; }),
      new RegExp('c68_acceptance_scope:' + foreign));
  });
}

test('C68 rejects a set that is not C68 or a component outside it', async () => {
  const f = await fixture('nginx');
  f.publication.manifestSet = 'c65-nginx';
  await assert.rejects(f.validate(), /c68_manifest/);
  const g = await fixture('nginx');
  g.publication.component = 'postgres';
  await assert.rejects(g.validate(), /c68_component/);
});

test('C68 Node passes with the owner acceptance of npm bundled tar and fails without it', async () => {
  const f = await fixture('node');
  const nodeResult = f.raw.Results.find(result => result.Type === 'node-pkg' && result.Target === 'Node.js');
  // All 20 tar findings of the real scan: 19 HIGH ones are accepted, the MEDIUM one never blocked.
  const accepted = nodeReport.Results[1].Vulnerabilities.filter(item => item.PkgName === 'tar');
  assert.deepEqual([accepted.length, accepted.filter(item => item.Severity === 'HIGH').length], [20, 19]);
  nodeResult.Vulnerabilities = [...(nodeResult.Vulnerabilities || []), ...structuredClone(accepted)];
  await assert.rejects(f.validate(), /c68_raw_findings/);
  fixture.acceptance = { owner: (raw, bytes) => adjudicateOwnerAcceptances(raw, bytes, { now: during }) };
  try {
    await f.validate();
    assert.equal(f.publication.security.ownerAcceptedFixedHighOrCritical, 19);
    fixture.acceptance = { owner: (raw, bytes) => adjudicateOwnerAcceptances(raw, bytes, { now: new Date('2027-02-01T00:00:00Z') }) };
    await assert.rejects(f.validate(), /c68_acceptance:owner/);
  } finally {
    fixture.acceptance = null;
  }
});

test('C68 Grafana keeps the C55 binary review and carries the OpenFGA acceptance', async () => {
  const f = await fixture('grafana');
  await f.validateGrafana();
  const binary = f.raw.Results.find(result => result.Type === 'gobinary' && result.Target === 'usr/share/grafana/bin/grafana');
  const openfga = openfgaReport.Results[2].Vulnerabilities.find(item => item.PkgName === 'github.com/openfga/openfga');
  binary.Vulnerabilities = [...(binary.Vulnerabilities || []), structuredClone(openfga)];
  await assert.rejects(f.validate(), /c68_raw_findings/);
  fixture.acceptance = { openfga: (raw, bytes, receipt) => adjudicateOpenfgaRisk(raw, bytes, receipt, { now: during }) };
  try {
    await f.validate();
    await f.validateGrafana();
    assert.equal(f.publication.security.riskAcceptedFixedHighOrCritical, 1);
  } finally {
    fixture.acceptance = null;
  }
});
