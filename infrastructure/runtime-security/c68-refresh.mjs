import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { dirname } from 'node:path';
import { summarizeReport, TRIVY_IMAGE } from './scan.mjs';
import { combinedScanSummary } from './scan-verdict.mjs';
import { C50_GO_TARGETS } from './c50-refresh.mjs';
import { OPENFGA_ACCEPTED_STATUS } from './grafana-openfga-acceptance.mjs';
import { C68_OVERLAY_LABEL, OWNER_ACCEPTED_STATUS } from './owner-risk-acceptances.mjs';

// C68 adds only the official Alpine busybox (CVE-2026-140044) and OpenSSL (CVE-2026-107494,
// CVE-2026-124709) packages to the active reviewed image of each component.
export const C68_PARENTS = Object.freeze({
  nginx: 'c65-nginx', phpmyadmin: 'c65-phpmyadmin', minio: 'c55-minio', mc: 'c55-mc',
  grafana: 'c55-grafana', certbot: 'c50-certbot', node: 'c40-node',
});
export const C68_COMPONENTS = Object.freeze(Object.keys(C68_PARENTS));
const ALPINE_324 = Object.freeze({ busybox: '1.37.0-r32', 'busybox-binsh': '1.37.0-r32', ssl_client: '1.37.0-r32',
  libcrypto3: '3.5.10-r0', libssl3: '3.5.10-r0' });
export const C68_PACKAGES = Object.freeze({
  ...Object.fromEntries(C68_COMPONENTS.map(component => [component, ALPINE_324])),
  certbot: Object.freeze({ busybox: '1.37.0-r31', 'busybox-binsh': '1.37.0-r31', ssl_client: '1.37.0-r31',
    libcrypto3: '3.5.10-r0', libssl3: '3.5.10-r0', openssl: '3.5.10-r0' }),
});
// The only owner acceptances a C68 publication may carry: OpenFGA in the C55 Grafana binary
// and the tar copy bundled inside npm of the development Node image.
const ACCEPTANCES = Object.freeze({ grafana: ['openfga', OPENFGA_ACCEPTED_STATUS], node: ['owner', OWNER_ACCEPTED_STATUS] });
const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');

function osInventory(report) {
  const os = (report.Results || []).filter(result => result.Class === 'os-pkgs');
  assert.equal(os.length, 1, 'c68_os_coverage');
  return (os[0].Packages || []).map(pkg => [pkg.Name, [pkg.Version, pkg.Release].filter(Boolean).join('-')]);
}

// The full accepted package inventory of the parent publication must stay, with only the
// C68 packages replaced. The application payload is compared inside the reviewed build.
export async function validateC68ActivationScan(publication, publicationPath, read) {
  const component = publication.component, parent = C68_PARENTS[component];
  assert.ok(parent, 'c68_component');
  assert.equal(publication.manifestSet, 'c68-' + component, 'c68_manifest');
  const directory = dirname(publicationPath).replaceAll('\\', '/');
  const [rawBytes, receiptBytes, parentBytes] = await Promise.all([
    read(directory + '/vulnerabilities.json'), read(directory + '/vulnerabilities.adjudications.json'),
    read('infrastructure/runtime-security/proofs/' + parent + '/publication/vulnerabilities.json'),
  ]);
  const raw = JSON.parse(rawBytes), receipt = JSON.parse(receiptBytes), previous = JSON.parse(parentBytes);
  assert.equal(raw.Metadata?.ImageID, publication.imageId, 'c68_scanned_image');
  assert.equal(raw.Metadata?.ImageConfig?.config?.Labels?.[C68_OVERLAY_LABEL.name], C68_OVERLAY_LABEL.value, 'c68_label');
  assert.equal(receipt.schema, 'otziv-image-adjudication-v1', 'c68_receipt_schema');
  assert.equal(receipt.rawReportSha256, sha256(rawBytes), 'c68_scan_hash');
  assert.equal(receipt.imageConfigId, publication.imageId, 'c68_receipt_image');
  assert.ok([publication.imageId, publication.reference.split('@')[1]].includes(receipt.immutableImageId), 'c68_immutable_image');
  assert.equal(receipt.rawReportModified, false, 'c68_raw_modified');
  assert.ok(!receipt.postgres || receipt.postgres.status === 'NOT_APPLICABLE', 'c68_postgres_scope');
  assert.ok(!receipt.gosu || receipt.gosu.status === 'NOT_APPLICABLE', 'c68_gosu_scope');
  assert.equal(receipt.alloy?.status, 'NOT_APPLICABLE', 'c68_alloy_scope');
  assert.deepEqual(receipt.alloy.decisions, [], 'c68_alloy_scope');
  if (component === 'grafana') {
    assert.equal(receipt.status, 'EXACT_BINARY_FIXED_CODE_PROVEN', 'c68_grafana_review');
  } else {
    assert.equal(receipt.status, 'NOT_APPLICABLE', 'c68_grafana_scope');
    assert.deepEqual(receipt.decisions, [], 'c68_grafana_scope');
  }
  for (const key of ['openfga', 'owner']) {
    const [allowed, status] = ACCEPTANCES[component] || [];
    if (allowed === key) assert.ok(receipt[key] === undefined || receipt[key].status === status, 'c68_acceptance:' + key);
    else assert.equal(receipt[key], undefined, 'c68_acceptance_scope:' + key);
  }

  assert.equal(raw.Metadata?.OS?.Family, 'alpine', 'c68_distribution');
  assert.equal(raw.Metadata.OS.Name, previous.Metadata?.OS?.Name, 'c68_alpine_release');
  const packages = C68_PACKAGES[component], before = osInventory(previous);
  for (const name of Object.keys(packages))
    assert.equal(before.filter(([item]) => item === name).length, 1, 'c68_parent_package:' + name);
  const expected = before.map(([name, version]) => [name, packages[name] ?? version]);
  assert.deepEqual(osInventory(raw).sort(), expected.sort(), 'c68_package_inventory');

  const results = raw.Results || [];
  for (const target of C50_GO_TARGETS[component] || []) {
    const binaries = results.filter(result => result.Type === 'gobinary' && result.Target === target);
    assert.equal(binaries.length, 1, 'c68_binary_coverage:' + target);
    const version = name => (binaries[0].Packages || []).filter(pkg => pkg.Name === name).map(pkg => pkg.Version);
    assert.deepEqual(version('golang.org/x/net'), ['v0.62.0'], 'c68_xnet_version:' + target);
    assert.deepEqual(version('stdlib'), ['v1.27.4'], 'c68_stdlib_version:' + target);
  }
  if (component === 'node') {
    const npm = results.filter(result => result.Type === 'node-pkg').flatMap(result => result.Packages || [])
      .filter(pkg => pkg.Name === 'npm');
    assert.deepEqual(npm.map(pkg => [pkg.Version, pkg.FilePath]),
      [['11.19.1', 'usr/local/lib/node_modules/npm/package.json']], 'c68_node_npm');
  }

  const actual = summarizeReport(raw);
  const reviewed = [receipt, receipt.openfga, receipt.owner].flatMap(proof => proof?.decisions || []).length;
  assert.equal(actual.high + actual.critical, reviewed, 'c68_raw_findings');
  const security = { ...combinedScanSummary(actual, { grafana: receipt, alloy: receipt.alloy,
    openfga: receipt.openfga ?? null, owner: receipt.owner ?? null }), scannerImage: TRIVY_IMAGE };
  assert.deepEqual(publication.security, security, 'c68_scan_summary');
  assert.equal(security.result, 'PASS', 'c68_scan_failed');
  assert.equal(security.effectiveBlockingFixedHighOrCritical, 0, 'c68_fixed_findings');
  assert.equal(security.effectiveUnfixedHighOrCritical, 0, 'c68_unfixed_findings');
  assert.equal(security.unresolvedRiskReview, 'NONE', 'c68_unresolved');
}
