import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readdir, readFile } from 'node:fs/promises';

// The owner's dated acceptances of 2026-12-03 for findings that had no usable fix: the tar
// copy bundled inside npm of the development Node image, and the OpenTelemetry collector
// receivers compiled into Tempo and Alloy. Each acceptance names the exact images, results,
// packages and advisories it covers, rechecks the repository facts that keep the code out of
// reach on every scan, and stops subtracting findings after expiresOn, so the gate fails
// again without any further change. A matching advisory in any other place is rejected.
export const OWNER_ACCEPTED_STATUS = 'OWNER_RISK_ACCEPTED_UNREACHABLE';
// Every C68 package-only overlay carries this label; the acceptances recognise an overlay by it
// together with the exact findings, since its image id exists only after the reviewed build.
export const C68_OVERLAY_LABEL = Object.freeze({ name: 'com.otziv.security.c68',
  value: 'C68: official Alpine busybox and OpenSSL security packages; application and unrelated packages unchanged' });
const DECISION_URL = new URL('./adjudications/owner-acceptances-c68/decision.json', import.meta.url);
const REPOSITORY_ROOT = new URL('../../', import.meta.url);
const COMPOSE_FILES = ['docker-compose.yaml', 'compose.yaml', 'compose.prod-local.yaml'];
const PRODUCTION_COMPOSE_FILES = ['docker-compose.yaml', 'compose.prod-local.yaml'];
const NGINX_DIRECTORY = 'infrastructure/nginx/';
const PRECONDITIONS = new Set(['otel-receivers-private', 'node-development-only']);
const DAY_MS = 86_400_000;
const DATE = /^\d{4}-\d{2}-\d{2}$/;
const IMAGE_ID = /^sha256:[a-f0-9]{64}$/;

const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');
const labelsOf = report => report.Metadata?.ImageConfig?.config?.Labels || {};
const fail = reason => { throw new Error('owner_acceptance_' + reason); };

function validImage(image) {
  return typeof image?.component === 'string' && Array.isArray(image.imageConfigIds) &&
    image.imageConfigIds.every(id => IMAGE_ID.test(id)) &&
    (image.overlayLabel === undefined || (typeof image.overlayLabel.name === 'string' &&
      /^com\.otziv\.security\.c\d+$/.test(image.overlayLabel.name) && typeof image.overlayLabel.value === 'string' &&
      image.overlayLabel.value.length > 20)) &&
    (image.imageConfigIds.length > 0 || image.overlayLabel !== undefined) &&
    typeof image.resultType === 'string' && typeof image.target === 'string' && /^[a-z]+$/.test(image.purlType) &&
    Array.isArray(image.packages) && image.packages.length > 0 &&
    image.packages.every(pkg => typeof pkg.name === 'string' && typeof pkg.version === 'string' &&
      Array.isArray(pkg.fixedVersions) && pkg.fixedVersions.length > 0);
}

export async function loadOwnerAcceptances(url = DECISION_URL) {
  const bytes = await readFile(url);
  const decision = JSON.parse(bytes);
  assert.equal(decision.schema, 'otziv-owner-risk-acceptances-v1', 'owner_acceptance_schema_invalid');
  assert.ok(DATE.test(decision.decidedOn) && DATE.test(decision.expiresOn) && decision.decidedOn < decision.expiresOn &&
    Array.isArray(decision.acceptances) && decision.acceptances.length > 0 &&
    decision.acceptances.every(item => typeof item.id === 'string' && Array.isArray(item.advisories) &&
      item.advisories.length > 0 && item.advisories.every(id => /^(CVE-\d{4}-\d+|GHSA(-[23456789cfghjmpqrvwx]{4}){3})$/.test(id)) &&
      item.severity === 'HIGH' && PRECONDITIONS.has(item.precondition) && typeof item.justification === 'string' &&
      Array.isArray(item.images) && item.images.length > 0 && item.images.every(validImage)),
  'owner_acceptance_decision_invalid');
  return { decision, decisionSha256: sha256(bytes) };
}

export function ownerAcceptanceExpired(decision, now) {
  const instant = now instanceof Date ? now.getTime() : Number.NaN;
  assert.ok(Number.isFinite(instant), 'owner_acceptance_clock_invalid');
  // The acceptance holds through the whole expiresOn day in UTC and ends at the next midnight.
  return instant >= Date.parse(`${decision.expiresOn}T00:00:00Z`) + DAY_MS;
}

// Every fixed HIGH or CRITICAL finding that carries an accepted advisory for an accepted package
// name is a candidate. A candidate outside the exact accepted image, result and version rejects.
export function ownerAcceptanceCandidates(report, decision) {
  const candidates = [];
  for (const [resultIndex, result] of (report.Results || []).entries()) {
    for (const [findingIndex, finding] of (result.Vulnerabilities || []).entries()) {
      if (!['HIGH', 'CRITICAL'].includes(finding.Severity) || !finding.FixedVersion) continue;
      for (const acceptance of decision.acceptances) {
        if (!acceptance.advisories.includes(finding.VulnerabilityID)) continue;
        if (!acceptance.images.some(image => image.packages.some(pkg => pkg.name === finding.PkgName))) continue;
        candidates.push({ resultIndex, findingIndex, result, finding, acceptance });
      }
    }
  }
  return candidates;
}

function imageMatches(report, image) {
  const labels = labelsOf(report);
  if (image.productVersion !== undefined && labels['org.opencontainers.image.version'] !== image.productVersion) return false;
  if (image.imageConfigIds.includes(report.Metadata?.ImageID)) return true;
  return image.overlayLabel !== undefined && labels[image.overlayLabel.name] === image.overlayLabel.value;
}

function bundledPackageVersion(report, image) {
  if (!image.bundledBy) return true;
  const owners = (report.Results || []).filter(result => result.Type === image.resultType && result.Target === image.target)
    .flatMap(result => result.Packages || []).filter(pkg => pkg.Name === image.bundledBy.name);
  return owners.length === 1 && owners[0].Version === image.bundledBy.version &&
    owners[0].FilePath === image.bundledBy.filePath;
}

function serviceBlock(text, name) {
  const lines = text.split(/\r?\n/);
  const start = lines.findIndex(line => line === `  ${name}:`);
  if (start < 0) return null;
  const end = lines.findIndex((line, index) => index > start && /^ {2}\S/.test(line));
  return lines.slice(start, end < 0 ? lines.length : end).join('\n');
}

function loopbackOnly(block) {
  if (/network_mode|^\s+(published|target|host_ip):/m.test(block)) return false;
  const ports = block.match(/^ {4}ports:\s*\n((?: {6}-.*\n?)*)/m);
  if (!ports) return !/^ {4}ports:/m.test(block);
  const entries = [...ports[1].matchAll(/^ {6}-\s+"?([^"\s]+)"?\s*$/gm)].map(match => match[1]);
  return entries.length > 0 && entries.every(value => value.startsWith('127.0.0.1:'));
}

// Tempo and Alloy receive telemetry only inside the Docker network: no published port except
// loopback in any Compose file, and no nginx location or upstream that forwards to them.
async function verifyOtelReceiversPrivate(root) {
  for (const file of COMPOSE_FILES) {
    const text = await readFile(new URL(file, root), 'utf8');
    for (const service of ['tempo', 'alloy']) {
      const block = serviceBlock(text, service);
      if (!block) fail('otel_service_missing');
      if (!loopbackOnly(block)) fail('otel_port_public');
    }
  }
  const directory = new URL(NGINX_DIRECTORY, root);
  for (const name of (await readdir(directory)).filter(entry => entry.endsWith('.conf'))) {
    const text = await readFile(new URL(name, directory), 'utf8');
    if (/(proxy_pass|grpc_pass|server)\s+(grpcs?:\/\/|https?:\/\/)?(otziv_)?(tempo|alloy)\b/.test(text)) fail('otel_proxy_public');
  }
}

// The Node image runs only the local development server of compose.yaml on loopback; the
// production Compose files never reference it.
async function verifyNodeDevelopmentOnly(root) {
  const development = serviceBlock(await readFile(new URL('compose.yaml', root), 'utf8'), 'frontend');
  const reference = development?.match(/^ {4}image:\s+(\S+@sha256:[a-f0-9]{64})\s*$/m)?.[1];
  if (!reference) fail('node_service_missing');
  if (!loopbackOnly(development)) fail('node_port_public');
  for (const file of PRODUCTION_COMPOSE_FILES) {
    const text = await readFile(new URL(file, root), 'utf8');
    if (text.includes(reference.split('@')[1]) || serviceBlock(text, 'frontend')) fail('node_in_production');
  }
}

export async function verifyOwnerAcceptancePreconditions(precondition, root = REPOSITORY_ROOT) {
  if (precondition === 'otel-receivers-private') return verifyOtelReceiversPrivate(root);
  if (precondition === 'node-development-only') return verifyNodeDevelopmentOnly(root);
  fail('precondition_unknown');
}

export async function adjudicateOwnerAcceptances(report, reportBytes, {
  now = new Date(), decisionUrl = DECISION_URL, repositoryRoot = REPOSITORY_ROOT } = {}) {
  const base = { schema: 'otziv-owner-risk-acceptance-v1', rawReportSha256: sha256(reportBytes), decisions: [] };
  try {
    const { decision, decisionSha256 } = await loadOwnerAcceptances(decisionUrl);
    const candidates = ownerAcceptanceCandidates(report, decision);
    if (!candidates.length) return { ...base, status: 'NOT_APPLICABLE' };
    if (ownerAcceptanceExpired(decision, now)) fail('expired');
    const seen = new Set(), decisions = [], preconditions = new Set();
    for (const { resultIndex, findingIndex, result, finding, acceptance } of candidates) {
      const position = `${resultIndex}:${findingIndex}`;
      if (seen.has(position)) fail('finding_overlap');
      seen.add(position);
      const image = acceptance.images.find(item => imageMatches(report, item));
      if (!image) fail('image_mismatch');
      const pkg = image.packages.find(item => item.name === finding.PkgName);
      if (!pkg || result.Type !== image.resultType || result.Target !== image.target ||
          finding.InstalledVersion !== pkg.version || !pkg.fixedVersions.includes(finding.FixedVersion) ||
          finding.Severity !== acceptance.severity || (image.pkgPath !== undefined && finding.PkgPath !== image.pkgPath) ||
          finding.PkgIdentifier?.PURL !== `pkg:${image.purlType}/${finding.PkgName}@${pkg.version}`)
        fail('finding_mismatch');
      if (!bundledPackageVersion(report, image)) fail('bundle_mismatch');
      preconditions.add(acceptance.precondition);
      decisions.push({ resultIndex, findingIndex, acceptance: acceptance.id, advisory: finding.VulnerabilityID,
        component: image.component, target: result.Target, package: finding.PkgName, version: finding.InstalledVersion,
        state: 'risk_accepted', expiresOn: decision.expiresOn, fixedHighOrCritical: true });
    }
    for (const precondition of preconditions) await verifyOwnerAcceptancePreconditions(precondition, repositoryRoot);
    return { ...base, status: OWNER_ACCEPTED_STATUS, decisionSha256, expiresOn: decision.expiresOn, decisions };
  } catch (error) {
    return { ...base, status: 'REJECTED',
      reason: /^owner_acceptance_[a-z_]+$/.test(error.message) ? error.message : 'owner_acceptance_inspection_failed' };
  }
}

export function effectiveOwnerAcceptanceSummary(summary, acceptance) {
  if (acceptance?.status !== OWNER_ACCEPTED_STATUS) return summary;
  const count = acceptance.decisions.filter(item => item.fixedHighOrCritical).length;
  const effective = summary.effectiveBlockingFixedHighOrCritical - count;
  assert.ok(count > 0 && count === acceptance.decisions.length && effective >= 0, 'owner_acceptance_count_invalid');
  // The caller re-applies FAIL for every rejected inspection, as for the other reviewed proofs.
  return { ...summary, ownerAcceptedFixedHighOrCritical: count, ownerAcceptanceExpiresOn: acceptance.expiresOn,
    effectiveBlockingFixedHighOrCritical: effective, result: effective ? 'FAIL' : 'PASS' };
}
