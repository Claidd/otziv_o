import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { readReviewedImageSet } from './reviewed-image-sets.mjs';
import { validateUnadjudicatedActivationScan } from './reviewed-image-defaults.mjs';
import { summarizeReport, TRIVY_IMAGE } from './scan.mjs';
import { combinedScanSummary } from './scan-verdict.mjs';

const root = new URL('../../', import.meta.url);
const prefix = 'infrastructure/runtime-security/';
const previous = prefix + 'proofs/c68-node/';
const current = prefix + 'proofs/c70-node/';
const read = path => readFile(new URL(path, root));
const json = async path => JSON.parse(await read(path));
const sha = data => createHash('sha256').update(data).digest('hex');

test('the reviewed C70 build uses the C68 publication, and activation needs its own proof pair', async () => {
  const parent = await json(previous + 'activation-candidate.json');
  const { manifest } = await readReviewedImageSet(fileURLToPath(root), 'c70-node');
  const [image] = manifest.images;
  assert.equal(image.candidateBaseRef, parent.reference);
  const recipe = await read(image.dockerfile);
  assert.equal(sha(recipe), image.dockerfileSha256);
  assert.deepEqual(recipe.toString().match(/^FROM .+$/gm), ['FROM ' + parent.reference]);
  assert.match((await read('.github/workflows/quality-gates.yml')).toString(), /^ {10}- c70-node\r?$/m);
  let active = (await json(prefix + 'reviewed-image-activations.json')).images.find(row => row.component === 'node');
  const candidateFile = current + 'activation-candidate.json';
  if (!existsSync(new URL(candidateFile, root))) {
    assert.deepEqual(active, parent);
    return;
  }
  const candidate = await json(candidateFile);
  if (active.manifest.path === prefix + 'reviewed-images-c72-node.json') {
    assert.deepEqual(active, await json(prefix + 'proofs/c72-node/activation-candidate.json'));
    assert.equal((await json(active.manifest.path)).images[0].candidateBaseRef, candidate.reference);
    await validateUnadjudicatedActivationScan(await json(active.publication.path), active.publication.path, read);
    active = candidate;
  } else {
    assert.deepEqual(active, candidate);
  }
  assert.equal(active.manifest.path, prefix + 'reviewed-images-c70-node.json');
  await validateUnadjudicatedActivationScan(await json(active.publication.path), active.publication.path, read);
});

// The simulated candidate exists only in memory. Release activation above always reads the real proof files.
async function simulate(change) {
  const from = previous + 'publication/';
  const path = current + 'publication/';
  const publication = await json(from + 'publication.json');
  const raw = await json(from + 'vulnerabilities.json');
  const receipt = await json(from + 'vulnerabilities.adjudications.json');
  const triage = await json(from + 'vulnerabilities.triage.json');
  publication.manifestSet = 'c70-node';
  raw.Metadata.ImageConfig.config.Labels['com.otziv.security.c70'] = 'C70: development Node runtime without global npm or npx';
  const node = raw.Results.find(result => result.Type === 'node-pkg');
  node.Packages = node.Packages.filter(pkg => !pkg.FilePath.startsWith('usr/local/lib/node_modules/npm/'));
  delete node.Vulnerabilities;
  delete receipt.owner;
  triage.findings = [];
  change?.(raw, node, receipt);
  const bytes = Buffer.from(JSON.stringify(raw));
  receipt.rawReportSha256 = triage.reportSHA256 = sha(bytes);
  publication.security = { ...combinedScanSummary(summarizeReport(raw), { grafana: receipt, alloy: receipt.alloy }), scannerImage: TRIVY_IMAGE };
  const files = new Map([
    [path + 'vulnerabilities.json', bytes],
    [path + 'vulnerabilities.adjudications.json', Buffer.from(JSON.stringify(receipt))],
    [path + 'vulnerabilities.triage.json', Buffer.from(JSON.stringify(triage))],
  ]);
  await validateUnadjudicatedActivationScan(publication, path + 'publication.json', file => files.get(file) ?? read(file));
}

test('C70 validates the complete Alpine and remaining Node package inventories', () => simulate());
test('C70 rejects missing OS packages, reintroduced npm, incomplete Node inventory, findings and exceptions', async () => {
  await assert.rejects(simulate(raw => raw.Results.find(entry => entry.Type === 'alpine').Packages.pop()), /c70_os_packages/);
  await assert.rejects(simulate((_, node) => node.Packages.push({
    Name: 'tar', Version: '7.5.22', FilePath: 'usr/local/lib/node_modules/npm/node_modules/tar/package.json',
  })), /c70_global_node_packages/);
  await assert.rejects(simulate((_, node) => node.Packages.pop()), /c70_global_node_packages/);
  await assert.rejects(simulate((_, node) => { node.Vulnerabilities = [{ Severity: 'HIGH', FixedVersion: '8.0.0' }]; }), /activation_raw_scan_findings/);
  await assert.rejects(simulate((_, node, receipt) => { receipt.owner = { decisions: [] }; }), /c70_owner_exception/);
});
