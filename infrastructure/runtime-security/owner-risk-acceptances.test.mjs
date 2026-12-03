import assert from 'node:assert/strict';
import { cp, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { gunzipSync } from 'node:zlib';
import test from 'node:test';
import { combinedScanSummary } from './scan-verdict.mjs';
import { summarizeReport } from './scan.mjs';
import { adjudicateOwnerAcceptances, C68_OVERLAY_LABEL, loadOwnerAcceptances, OWNER_ACCEPTED_STATUS,
  verifyOwnerAcceptancePreconditions } from './owner-risk-acceptances.mjs';

const evidence = new URL('./adjudications/owner-acceptances-c68/', import.meta.url);
const repository = new URL('../../', import.meta.url);
const during = new Date('2026-12-04T00:00:00Z');
const lastMoment = new Date('2027-01-31T23:59:59.999Z');
const expired = new Date('2027-02-01T00:00:00Z');
const clone = value => structuredClone(value);
const encoded = value => Buffer.from(JSON.stringify(value));
const C68_LABEL = 'C68: official Alpine busybox and OpenSSL security packages; application and unrelated packages unchanged';
const TAR_ADVISORIES = ['CVE-2026-140230', 'CVE-2026-140231', 'CVE-2026-140234', 'CVE-2026-140235', 'CVE-2026-140236',
  'CVE-2026-140238', 'CVE-2026-140239', 'CVE-2026-140240', 'CVE-2026-140241', 'CVE-2026-140242', 'CVE-2026-140244',
  'CVE-2026-140245', 'CVE-2026-140246', 'CVE-2026-140247', 'CVE-2026-140248', 'CVE-2026-140249', 'CVE-2026-140250',
  'CVE-2026-140251', 'CVE-2026-140252'];

async function evidenceFor(component) {
  const reportBytes = gunzipSync(await readFile(new URL(`${component}-scan-report.json.gz`, evidence)));
  const receipt = JSON.parse(await readFile(new URL(`${component}-scan-receipt.json`, evidence), 'utf8'));
  return { reportBytes, report: JSON.parse(reportBytes), receipt };
}
const tempo = await evidenceFor('tempo');
const alloy = await evidenceFor('alloy');
const node = await evidenceFor('node');

const verdict = (report, receipt, owner) => combinedScanSummary(summarizeReport(report), {
  grafana: receipt, alloy: receipt.alloy, postgres: receipt.postgres ?? null, gosu: receipt.gosu ?? null,
  openfga: receipt.openfga ?? null, owner });
const accept = (report, bytes = encoded(report), options = {}) =>
  adjudicateOwnerAcceptances(report, bytes, { now: during, ...options });
const findingAt = (report, resultIndex, findingIndex) => report.Results[resultIndex].Vulnerabilities[findingIndex];

test('the owner decision names exactly the accepted advisories, images and expiry', async () => {
  const { decision } = await loadOwnerAcceptances();
  assert.deepEqual([decision.decidedOn, decision.expiresOn], ['2026-12-03', '2027-01-31']);
  assert.deepEqual(decision.acceptances.map(item => [item.id, item.precondition, item.images.map(image => image.component)]), [
    ['otel-collector-receivers-tempo-alloy', 'otel-receivers-private', ['tempo', 'alloy']],
    ['npm-bundled-tar-node-development', 'node-development-only', ['node']]]);
  assert.deepEqual(decision.acceptances[0].advisories, ['GHSA-vf52-ppm4-c35w']);
  assert.deepEqual(decision.acceptances[1].advisories, TAR_ADVISORIES);
  assert.deepEqual(decision.acceptances[1].images[0].overlayLabel, { name: 'com.otziv.security.c68', value: C68_LABEL });
  // The decision names the same label every C68 recipe writes and the OpenFGA acceptance reads.
  assert.deepEqual(decision.acceptances[1].images[0].overlayLabel, { ...C68_OVERLAY_LABEL });
});

test('the real Tempo and Alloy scans pass only with the OpenTelemetry acceptance', async () => {
  for (const [{ report, reportBytes, receipt }, positions] of [[tempo, ['1:0', '1:1']], [alloy, ['1:6', '1:7']]]) {
    assert.equal(verdict(report, receipt, null).result, 'FAIL');
    const owner = await accept(report, reportBytes);
    assert.equal(owner.status, OWNER_ACCEPTED_STATUS, owner.reason);
    assert.deepEqual(owner.decisions.map(item => `${item.resultIndex}:${item.findingIndex}`), positions);
    assert.ok(owner.decisions.every(item => item.advisory === 'GHSA-vf52-ppm4-c35w' && item.expiresOn === '2027-01-31'));
    const result = verdict(report, receipt, owner);
    assert.deepEqual([result.result, result.ownerAcceptedFixedHighOrCritical, result.effectiveBlockingFixedHighOrCritical],
      ['PASS', 2, 0]);
  }
});

test('the real Node scan subtracts the 19 bundled tar findings and still fails on the Alpine packages', async () => {
  const owner = await accept(node.report, node.reportBytes);
  assert.equal(owner.status, OWNER_ACCEPTED_STATUS, owner.reason);
  assert.deepEqual(owner.decisions.map(item => item.advisory).sort(), [...TAR_ADVISORIES].sort());
  assert.ok(owner.decisions.every(item => item.package === 'tar' && item.version === '7.5.22' && item.target === 'Node.js'));
  const result = verdict(node.report, node.receipt, owner);
  assert.deepEqual([result.result, result.ownerAcceptedFixedHighOrCritical, result.effectiveBlockingFixedHighOrCritical],
    ['FAIL', 19, 7]);
});

test('a C68 overlay of the Node image is accepted by its label once the Alpine packages are fixed', async () => {
  const overlay = clone(node.report);
  overlay.Metadata.ImageID = 'sha256:' + 'c'.repeat(64);
  overlay.Metadata.ImageConfig.config.Labels = { ...overlay.Metadata.ImageConfig.config.Labels, 'com.otziv.security.c68': C68_LABEL };
  overlay.Results[0].Vulnerabilities = overlay.Results[0].Vulnerabilities.filter(item => !item.FixedVersion ||
    !['HIGH', 'CRITICAL'].includes(item.Severity));
  const owner = await accept(overlay);
  assert.equal(owner.status, OWNER_ACCEPTED_STATUS, owner.reason);
  assert.equal(verdict(overlay, node.receipt, owner).result, 'PASS');

  const unlabeled = clone(overlay);
  delete unlabeled.Metadata.ImageConfig.config.Labels['com.otziv.security.c68'];
  assert.equal((await accept(unlabeled)).reason, 'owner_acceptance_image_mismatch');
  const relabeled = clone(overlay);
  relabeled.Metadata.ImageConfig.config.Labels['com.otziv.security.c68'] = 'C68: something else entirely, not the reviewed recipe';
  assert.equal((await accept(relabeled)).reason, 'owner_acceptance_image_mismatch');
});

test('the acceptance ends after the expiry day and the gate fails again', async () => {
  assert.equal((await accept(tempo.report, tempo.reportBytes, { now: lastMoment })).status, OWNER_ACCEPTED_STATUS);
  const late = await accept(tempo.report, tempo.reportBytes, { now: expired });
  assert.deepEqual([late.status, late.reason, late.decisions.length], ['REJECTED', 'owner_acceptance_expired', 0]);
  assert.equal(verdict(tempo.report, tempo.receipt, late).result, 'FAIL');
});

test('another image, version, target, path, severity or bundling npm is refused', async () => {
  const cases = [
    [report => { report.Metadata.ImageID = 'sha256:' + 'd'.repeat(64); }, tempo, 'owner_acceptance_image_mismatch'],
    [report => { report.Metadata.ImageConfig.config.Labels['org.opencontainers.image.version'] = '2.10.9'; }, tempo,
      'owner_acceptance_image_mismatch'],
    [report => { findingAt(report, 1, 0).InstalledVersion = 'v0.151.0'; }, tempo, 'owner_acceptance_finding_mismatch'],
    [report => { findingAt(report, 1, 0).FixedVersion = '1.72.0'; }, tempo, 'owner_acceptance_finding_mismatch'],
    [report => { report.Results[1].Target = 'usr/bin/tempo-cli'; }, tempo, 'owner_acceptance_finding_mismatch'],
    [report => { findingAt(report, 1, 0).Severity = 'CRITICAL'; }, tempo, 'owner_acceptance_finding_mismatch'],
    [report => { findingAt(report, 1, 0).PkgIdentifier.PURL = 'pkg:golang/example.com/fork@v0.150.0'; }, tempo,
      'owner_acceptance_finding_mismatch'],
    [report => { findingAt(report, 1, 6).InstalledVersion = 'v1.65.0'; }, alloy, 'owner_acceptance_finding_mismatch'],
    [report => { findingAt(report, 1, 10).PkgPath = 'app/node_modules/tar/package.json'; }, node,
      'owner_acceptance_finding_mismatch'],
    [report => { findingAt(report, 1, 10).InstalledVersion = '7.5.23'; }, node, 'owner_acceptance_finding_mismatch'],
    [report => { report.Results[1].Packages.find(item => item.Name === 'npm').Version = '11.20.0'; }, node,
      'owner_acceptance_bundle_mismatch'],
  ];
  for (const [mutate, { report }, reason] of cases) {
    const changed = clone(report);
    mutate(changed);
    const owner = await accept(changed);
    assert.deepEqual([owner.status, owner.reason, owner.decisions.length], ['REJECTED', reason, 0], reason);
  }
});

test('the accepted advisory elsewhere, or no accepted advisory at all, never subtracts a finding', async () => {
  const moved = clone(tempo.report);
  moved.Results.push({ ...clone(moved.Results[1]), Target: 'usr/local/bin/other' });
  assert.equal((await accept(moved)).reason, 'owner_acceptance_finding_mismatch');

  const unrelated = clone(tempo.report);
  for (const result of unrelated.Results) result.Vulnerabilities = (result.Vulnerabilities || [])
    .map(item => ({ ...item, VulnerabilityID: 'CVE-2026-1' }));
  const owner = await accept(unrelated);
  assert.deepEqual([owner.status, owner.decisions.length], ['NOT_APPLICABLE', 0]);
  assert.equal(verdict(unrelated, tempo.receipt, owner).result, 'FAIL');
});

test('an accepted finding cannot also be claimed by another reviewed proof', async () => {
  const owner = await accept(tempo.report, tempo.reportBytes);
  const openfga = { status: 'OWNER_RISK_ACCEPTED_UNREACHABLE', expiresOn: '2027-01-31',
    decisions: [{ resultIndex: 1, findingIndex: 0, fixedHighOrCritical: true }] };
  assert.throws(() => verdict(tempo.report, { ...tempo.receipt, openfga }, owner), /scan_verdict_overlapping_decisions/);
});

test('a rejected acceptance fails the scan and PostgreSQL verdicts never take an owner acceptance', async () => {
  const rejected = { schema: 'otziv-owner-risk-acceptance-v1', status: 'REJECTED', reason: 'owner_acceptance_expired', decisions: [] };
  const clean = clone(tempo.report);
  for (const result of clean.Results) result.Vulnerabilities = [];
  assert.equal(verdict(clean, tempo.receipt, null).result, 'PASS');
  assert.equal(verdict(clean, tempo.receipt, rejected).result, 'FAIL');
  const owner = await accept(tempo.report, tempo.reportBytes);
  assert.throws(() => combinedScanSummary(summarizeReport(tempo.report),
    { postgres: { status: 'EXACT_RUNTIME_VERIFIED', decisions: [] }, owner }), /scan_verdict_owner_acceptance_outside_scope/);
});

async function repositoryCopy(t) {
  const root = await mkdtemp(join(tmpdir(), 'owner-acceptance-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  for (const file of ['docker-compose.yaml', 'compose.yaml', 'compose.prod-local.yaml'])
    await cp(new URL(file, repository), join(root, file));
  await mkdir(join(root, 'infrastructure', 'nginx'), { recursive: true });
  for (const file of ['prod.conf', 'prod-local.conf'])
    await cp(new URL(`infrastructure/nginx/${file}`, repository), join(root, 'infrastructure', 'nginx', file));
  const url = pathToFileURL(root + '/');
  const edit = async (file, change) => {
    const path = join(root, ...file.split('/'));
    await writeFile(path, change(await readFile(path, 'utf8')));
  };
  return { url, edit };
}

const serviceLine = (name, line) => text => text.replace(new RegExp(`^  ${name}:\\r?\\n`, 'm'), match => match + line);

test('the repository keeps Tempo, Alloy and the Node development server private today', async () => {
  await verifyOwnerAcceptancePreconditions('otel-receivers-private');
  await verifyOwnerAcceptancePreconditions('node-development-only');
});

test('a published OpenTelemetry port or an nginx route to Tempo or Alloy withdraws the acceptance', async t => {
  const cases = [
    ['docker-compose.yaml', serviceLine('tempo', '    ports:\n      - "4317:4317"\n'), 'owner_acceptance_otel_port_public'],
    ['compose.prod-local.yaml', serviceLine('alloy', '    ports:\n      - "0.0.0.0:12345:12345"\n'), 'owner_acceptance_otel_port_public'],
    ['docker-compose.yaml', serviceLine('alloy', '    ports:\n      - target: 12345\n        published: 12345\n'),
      'owner_acceptance_otel_port_public'],
    ['compose.yaml', text => text.replace('"127.0.0.1:4317:4317"', '"4317:4317"'), 'owner_acceptance_otel_port_public'],
    ['docker-compose.yaml', serviceLine('tempo', '    network_mode: host\n'), 'owner_acceptance_otel_port_public'],
    ['docker-compose.yaml', text => text.replace(/^ {2}tempo:\r?\n/m, '  tempo-renamed:\n'), 'owner_acceptance_otel_service_missing'],
    ['infrastructure/nginx/prod.conf', text => text + '\nserver { location /otlp { proxy_pass http://tempo:4318; } }\n',
      'owner_acceptance_otel_proxy_public'],
    ['infrastructure/nginx/prod-local.conf', text => text + '\nupstream otlp { server alloy:12345; }\n',
      'owner_acceptance_otel_proxy_public'],
  ];
  for (const [file, change, reason] of cases) {
    const { url, edit } = await repositoryCopy(t);
    await edit(file, change);
    await verifyOwnerAcceptancePreconditions('node-development-only', url);
    await assert.rejects(verifyOwnerAcceptancePreconditions('otel-receivers-private', url), new RegExp(reason), file + reason);
    const owner = await accept(tempo.report, tempo.reportBytes, { repositoryRoot: url });
    assert.deepEqual([owner.status, owner.reason], ['REJECTED', reason]);
  }
});

test('the Node image in production Compose or on a public port withdraws the acceptance', async t => {
  const compose = await readFile(new URL('compose.yaml', repository), 'utf8');
  const reference = compose.match(/^ {2}frontend:\r?\n {4}image:\s+(\S+)/m)[1];
  const cases = [
    ['compose.yaml', text => text.replace('"127.0.0.1:4200:4200"', '"4200:4200"'), 'owner_acceptance_node_port_public'],
    ['docker-compose.yaml', text => text + `\n# ${reference}\n`, 'owner_acceptance_node_in_production'],
    ['compose.prod-local.yaml', serviceLine('alloy', `    image: ${reference}\n`), 'owner_acceptance_node_in_production'],
    ['compose.yaml', text => text.replace(/^ {2}frontend:\r?\n {4}image:.*\r?\n/m, '  frontend:\n    build: ./frontend\n'),
      'owner_acceptance_node_service_missing'],
  ];
  for (const [file, change, reason] of cases) {
    const { url, edit } = await repositoryCopy(t);
    await edit(file, change);
    await assert.rejects(verifyOwnerAcceptancePreconditions('node-development-only', url), new RegExp(reason), reason);
    const owner = await accept(node.report, node.reportBytes, { repositoryRoot: url });
    assert.deepEqual([owner.status, owner.reason], ['REJECTED', reason]);
  }
});

test('a damaged or widened decision file is refused', async t => {
  const { decision } = await loadOwnerAcceptances();
  const directory = await mkdtemp(join(tmpdir(), 'owner-decision-'));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const cases = [
    value => { value.expiresOn = value.decidedOn; },
    value => { value.acceptances[0].severity = 'CRITICAL'; },
    value => { value.acceptances[0].precondition = 'none'; },
    value => { value.acceptances[1].images[0].imageConfigIds = []; delete value.acceptances[1].images[0].overlayLabel; },
    value => { value.acceptances[1].images[0].overlayLabel.name = 'org.opencontainers.image.title'; },
    value => { value.acceptances[0].advisories.push('not-an-advisory'); },
  ];
  for (const [index, mutate] of cases.entries()) {
    const changed = clone(decision);
    mutate(changed);
    const url = pathToFileURL(join(directory, `decision-${index}.json`));
    await writeFile(url, JSON.stringify(changed));
    const owner = await accept(tempo.report, tempo.reportBytes, { decisionUrl: url });
    assert.deepEqual([owner.status, owner.reason], ['REJECTED', 'owner_acceptance_decision_invalid'], String(index));
  }
});
