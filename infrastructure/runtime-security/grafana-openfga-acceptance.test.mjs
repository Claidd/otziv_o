import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { cp, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { gunzipSync } from 'node:zlib';
import test from 'node:test';
import { combinedScanSummary } from './scan-verdict.mjs';
import { summarizeReport } from './scan.mjs';
import { adjudicateOpenfgaRisk, loadOpenfgaDecision, OPENFGA_ACCEPTED_STATUS,
  verifyOpenfgaPreconditions } from './grafana-openfga-acceptance.mjs';
import { C68_OVERLAY_LABEL } from './owner-risk-acceptances.mjs';

const proof = new URL('./adjudications/grafana-openfga-c55/', import.meta.url);
const repository = new URL('../../', import.meta.url);
const reportBytes = gunzipSync(await readFile(new URL('scan-report.json.gz', proof)));
const report = JSON.parse(reportBytes);
const { alloy, ...grafana } = JSON.parse(await readFile(new URL('scan-receipt.json', proof), 'utf8'));
const { decision } = await loadOpenfgaDecision();
const during = new Date('2026-12-04T00:00:00Z');
const lastMoment = new Date('2027-01-31T23:59:59.999Z');
const expired = new Date('2027-02-01T00:00:00Z');
const clone = value => structuredClone(value);
const encoded = value => Buffer.from(JSON.stringify(value));
const provenFor = bytes => ({ ...grafana, rawReportSha256: createHash('sha256').update(bytes).digest('hex') });
const verdict = (scanReport, openfga, grafanaProof = grafana) =>
  combinedScanSummary(summarizeReport(scanReport), { grafana: grafanaProof, alloy, openfga });

test('the real C55 Grafana scan passes only with the owner acceptance of the one OpenFGA finding', async () => {
  const raw = summarizeReport(report);
  assert.deepEqual([raw.high, raw.critical, raw.blockingFixedHighOrCritical], [3, 0, 3]);
  assert.equal(combinedScanSummary(raw, { grafana, alloy }).result, 'FAIL');
  assert.equal(combinedScanSummary(raw, { grafana, alloy }).effectiveBlockingFixedHighOrCritical, 1);

  const openfga = await adjudicateOpenfgaRisk(report, reportBytes, grafana, { now: during });
  assert.equal(openfga.status, OPENFGA_ACCEPTED_STATUS, openfga.reason);
  assert.deepEqual(openfga.decisions.map(item => [item.resultIndex, item.findingIndex, item.cve, item.package, item.version]),
    [[2, 2, 'CVE-2026-137181', 'github.com/openfga/openfga', 'v1.18.0']]);
  const result = verdict(report, openfga);
  assert.equal(result.result, 'PASS');
  assert.deepEqual([result.high, result.adjudicatedFixedHighOrCritical, result.riskAcceptedFixedHighOrCritical,
    result.effectiveBlockingFixedHighOrCritical, result.riskAcceptanceExpiresOn], [3, 2, 1, 0, '2027-01-31']);
});

test('the acceptance ends after the expiry day and the gate fails again', async () => {
  assert.equal((await adjudicateOpenfgaRisk(report, reportBytes, grafana, { now: lastMoment })).status, OPENFGA_ACCEPTED_STATUS);
  const late = await adjudicateOpenfgaRisk(report, reportBytes, grafana, { now: expired });
  assert.deepEqual([late.status, late.reason, late.decisions.length], ['REJECTED', 'openfga_acceptance_expired', 0]);
  assert.equal(verdict(report, late).result, 'FAIL');
  assert.equal(decision.expiresOn, '2027-01-31');
});

test('another binary, image, report or an unproven Grafana binary is refused', async () => {
  const cases = [
    [{ ...grafana, status: 'REJECTED', decisions: [] }, 'openfga_acceptance_binary_unproven'],
    [{ ...grafana, binarySha256: 'a'.repeat(64) }, 'openfga_acceptance_binary_unproven'],
    [{ ...grafana, rawReportSha256: 'b'.repeat(64) }, 'openfga_acceptance_binary_unproven'],
    [null, 'openfga_acceptance_binary_unproven'],
  ];
  for (const [grafanaProof, reason] of cases) {
    const result = await adjudicateOpenfgaRisk(report, reportBytes, grafanaProof, { now: during });
    assert.deepEqual([result.status, result.reason], ['REJECTED', reason]);
  }
  const relabelled = clone(report);
  relabelled.Metadata.ImageConfig.config.Labels['org.opencontainers.image.version'] = '12.4.11+otziv.1';
  const other = await adjudicateOpenfgaRisk(relabelled, Buffer.from(JSON.stringify(relabelled)), grafana, { now: during });
  assert.deepEqual([other.status, other.reason], ['REJECTED', 'openfga_acceptance_image_mismatch']);
});

test('the C68 package-only overlay of the same Grafana binary keeps the acceptance', async () => {
  const overlay = clone(report);
  overlay.Metadata.ImageID = 'sha256:' + 'e'.repeat(64);
  overlay.Metadata.ImageConfig.config.Labels[C68_OVERLAY_LABEL.name] = C68_OVERLAY_LABEL.value;
  const bytes = encoded(overlay);
  const accepted = await adjudicateOpenfgaRisk(overlay, bytes, provenFor(bytes), { now: during });
  assert.equal(accepted.status, OPENFGA_ACCEPTED_STATUS, accepted.reason);
  assert.equal(verdict(overlay, accepted, provenFor(bytes)).result, 'PASS');

  const cases = [
    [image => { delete image.Metadata.ImageConfig.config.Labels[C68_OVERLAY_LABEL.name]; }, null,
      'openfga_acceptance_image_mismatch'],
    [image => { image.Metadata.ImageConfig.config.Labels[C68_OVERLAY_LABEL.name] = 'C68: another recipe'; }, null,
      'openfga_acceptance_image_mismatch'],
    [image => { image.Metadata.ImageConfig.config.Labels['org.opencontainers.image.version'] = '12.4.11+otziv.1'; }, null,
      'openfga_acceptance_image_mismatch'],
    [() => {}, proof => ({ ...proof, binarySha256: 'a'.repeat(64) }), 'openfga_acceptance_binary_unproven'],
  ];
  for (const [mutate, proofChange, reason] of cases) {
    const changed = clone(overlay);
    mutate(changed);
    const changedBytes = encoded(changed);
    const proof = proofChange ? proofChange(provenFor(changedBytes)) : provenFor(changedBytes);
    const result = await adjudicateOpenfgaRisk(changed, changedBytes, proof, { now: during });
    assert.deepEqual([result.status, result.reason], ['REJECTED', reason]);
  }
});

test('a different OpenFGA version, fix or package for the same CVE is refused', async () => {
  for (const change of [{ InstalledVersion: 'v1.18.1' }, { FixedVersion: '1.24.0' }, { PkgName: 'github.com/other/openfga' },
    { Severity: 'CRITICAL' }]) {
    const changed = clone(report);
    Object.assign(changed.Results[2].Vulnerabilities[2], change);
    const bytes = encoded(changed);
    const result = await adjudicateOpenfgaRisk(changed, bytes, provenFor(bytes), { now: during });
    assert.deepEqual([result.status, result.reason], ['REJECTED', 'openfga_acceptance_finding_mismatch']);
  }
});

test('a new HIGH finding beside the accepted one still blocks the image', async () => {
  const extended = clone(report);
  extended.Results[2].Vulnerabilities.push({ ...clone(report.Results[2].Vulnerabilities[2]),
    VulnerabilityID: 'CVE-2026-999999' });
  const openfga = await adjudicateOpenfgaRisk(report, reportBytes, grafana, { now: during });
  const result = verdict(extended, openfga);
  assert.deepEqual([result.result, result.effectiveBlockingFixedHighOrCritical], ['FAIL', 1]);
  const twice = clone(report);
  twice.Results[2].Vulnerabilities.push(clone(report.Results[2].Vulnerabilities[2]));
  const twiceBytes = encoded(twice);
  const duplicated = await adjudicateOpenfgaRisk(twice, twiceBytes, provenFor(twiceBytes), { now: during });
  assert.deepEqual([duplicated.status, duplicated.reason], ['REJECTED', 'openfga_acceptance_finding_mismatch']);
});

test('an image without the finding is not affected and keeps the former verdict', async () => {
  const fixed = clone(report);
  fixed.Results[2].Vulnerabilities.splice(2, 1);
  const openfga = await adjudicateOpenfgaRisk(fixed, Buffer.from(JSON.stringify(fixed)), grafana, { now: expired });
  assert.equal(openfga.status, 'NOT_APPLICABLE');
  const raw = summarizeReport(fixed);
  assert.deepEqual(combinedScanSummary(raw, { grafana, alloy, openfga }), combinedScanSummary(raw, { grafana, alloy }));
});

test('the acceptance never subtracts in a PostgreSQL verdict or over another proof position', async () => {
  const openfga = await adjudicateOpenfgaRisk(report, reportBytes, grafana, { now: during });
  const raw = summarizeReport(report);
  assert.throws(() => combinedScanSummary(raw, { grafana, alloy, openfga,
    postgres: { status: 'EXACT_RUNTIME_VERIFIED', decisions: [] } }), /openfga_acceptance_outside_grafana/);
  const overlapping = { ...openfga, decisions: [{ ...openfga.decisions[0], findingIndex: 0 }] };
  assert.throws(() => combinedScanSummary(raw, { grafana, alloy, openfga: overlapping }), /overlapping/);
  assert.throws(() => combinedScanSummary(raw, { grafana, alloy, openfga: { ...openfga, status: 'ACCEPTED' } }), /unknown_status/);
});

async function repositoryCopy(edit) {
  const root = await mkdtemp(join(tmpdir(), 'otziv-openfga-'));
  for (const file of ['docker-compose.yaml', 'compose.yaml', 'compose.prod-local.yaml'])
    await cp(new URL(file, repository), join(root, file));
  await cp(new URL('infrastructure/grafana/', repository), join(root, 'infrastructure/grafana'), { recursive: true });
  await mkdir(join(root, 'infrastructure/nginx'), { recursive: true });
  for (const file of ['prod.conf', 'prod-local.conf'])
    await cp(new URL(`infrastructure/nginx/${file}`, repository), join(root, 'infrastructure/nginx', file));
  if (edit) await edit(root);
  return root;
}

async function replaceIn(root, file, from, to) {
  const path = join(root, file);
  const text = (await readFile(path, 'utf8')).replaceAll('\r\n', '\n');
  assert.ok(text.includes(from), `${file}: ${from}`);
  await writeFile(path, text.replace(from, to));
}

test('the repository keeps OpenFGA authorization off and Grafana private', async () => {
  await verifyOpenfgaPreconditions(repository);
  const edits = [
    [root => replaceIn(root, 'docker-compose.yaml', '      GF_METRICS_ENABLED: "true"\n',
      '      GF_METRICS_ENABLED: "true"\n      GF_FEATURE_TOGGLES_ENABLE: zanzana\n'), 'openfga_acceptance_authorization_configured'],
    [root => writeFile(join(root, 'infrastructure/grafana/provisioning/grafana.ini'), '[feature_toggles]\nzanzana = true\n'),
      'openfga_acceptance_authorization_configured'],
    [root => replaceIn(root, 'compose.yaml', '"127.0.0.1:3000:3000"', '"3000:3000"'), 'openfga_acceptance_port_not_loopback'],
    [root => replaceIn(root, 'docker-compose.yaml', '      - "127.0.0.1:${GRAFANA_LOCAL_PORT:-3001}:3000"\n',
      '      - "127.0.0.1:${GRAFANA_LOCAL_PORT:-3001}:3000"\n      - 0.0.0.0:3002:3000\n'), 'openfga_acceptance_port_not_loopback'],
    [root => replaceIn(root, 'infrastructure/nginx/prod.conf', '        deny all;\n\n        proxy_pass http://otziv_grafana;',
      '        allow all;\n\n        proxy_pass http://otziv_grafana;'), 'openfga_acceptance_proxy_public'],
    [root => replaceIn(root, 'infrastructure/nginx/prod.conf', '        allow 192.168.0.0/16;\n        deny all;\n\n        proxy_pass http://otziv_grafana;',
      '        allow 0.0.0.0/0;\n        deny all;\n\n        proxy_pass http://otziv_grafana;'), 'openfga_acceptance_proxy_public'],
  ];
  for (const [edit, reason] of edits) {
    const root = await repositoryCopy(edit);
    try {
      await assert.rejects(verifyOpenfgaPreconditions(pathToFileURL(root + '/')), new RegExp(reason));
      const result = await adjudicateOpenfgaRisk(report, reportBytes, grafana,
        { now: during, repositoryRoot: pathToFileURL(root + '/') });
      assert.deepEqual([result.status, result.reason], ['REJECTED', reason]);
      assert.equal(verdict(report, result).result, 'FAIL');
    } finally {
      await rm(root, { recursive: true, force: true });
    }
  }
});
