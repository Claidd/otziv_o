import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readdir, readFile } from 'node:fs/promises';
import { C68_OVERLAY_LABEL } from './owner-risk-acceptances.mjs';

// The owner's time-limited acceptance of CVE-2026-137181 (OpenFGA) in the exact C55 Grafana binary.
// It never covers another finding, binary or image, needs the C55 fixed-code proof of the same
// raw report, rechecks the repository facts that keep the vulnerable path unreachable, and stops
// subtracting the finding after expiresOn, so the gate fails again without any further change.
// The C68 package-only overlay of that image keeps the same product version and Grafana binary;
// it is accepted only with the same fixed-code proof of that binary sha256.
export const OPENFGA_ACCEPTED_STATUS = 'OWNER_RISK_ACCEPTED_UNREACHABLE';
const PROOF_ROOT = new URL('./adjudications/grafana-openfga-c55/', import.meta.url);
const REPOSITORY_ROOT = new URL('../../', import.meta.url);
const COMPOSE_FILES = ['docker-compose.yaml', 'compose.yaml', 'compose.prod-local.yaml'];
const NGINX_DIRECTORY = 'infrastructure/nginx/';
const PRODUCTION_NGINX_FILE = 'prod.conf';
const GRAFANA_CONFIG_DIRECTORY = 'infrastructure/grafana/';
const PRIVATE_SOURCES = new Set(['127.0.0.1', '10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16']);
const FORBIDDEN_CONFIGURATION = /zanzana|feature_toggles|GF_FEATURE_TOGGLES/i;
const DAY_MS = 86_400_000;

const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');
const labelsOf = report => report.Metadata?.ImageConfig?.config?.Labels || {};

export async function loadOpenfgaDecision(root = PROOF_ROOT) {
  const bytes = await readFile(new URL('decision.json', root));
  const decision = JSON.parse(bytes);
  assert.equal(decision.schema, 'otziv-grafana-openfga-risk-acceptance-v1', 'openfga_acceptance_schema_invalid');
  assert.ok(/^CVE-\d{4}-\d+$/.test(decision.cve) && decision.state === 'risk_accepted' &&
    /^\d{4}-\d{2}-\d{2}$/.test(decision.expiresOn) && /^\d{4}-\d{2}-\d{2}$/.test(decision.decidedOn) &&
    decision.decidedOn < decision.expiresOn && /^[a-f0-9]{64}$/.test(decision.image?.binarySha256 || '') &&
    /^sha256:[a-f0-9]{64}$/.test(decision.image?.imageConfigId || ''), 'openfga_acceptance_decision_invalid');
  return { decision, decisionSha256: sha256(bytes) };
}

export function acceptanceExpired(decision, now) {
  const instant = now instanceof Date ? now.getTime() : Number.NaN;
  assert.ok(Number.isFinite(instant), 'openfga_acceptance_clock_invalid');
  // The acceptance holds through the whole expiresOn day in UTC and ends at the next midnight.
  return instant >= Date.parse(`${decision.expiresOn}T00:00:00Z`) + DAY_MS;
}

export function matchingOpenfgaFindings(report, decision) {
  const matches = [];
  for (const [resultIndex, result] of (report.Results || []).entries()) {
    if (result.Type !== 'gobinary' || result.Target !== decision.image.binaryPath) continue;
    for (const [findingIndex, finding] of (result.Vulnerabilities || []).entries()) {
      if (finding.VulnerabilityID !== decision.cve) continue;
      matches.push({ resultIndex, findingIndex, finding });
    }
  }
  return matches;
}

function serviceBlock(text, name) {
  const lines = text.split(/\r?\n/);
  const start = lines.findIndex(line => line === `  ${name}:`);
  if (start < 0) return null;
  const end = lines.findIndex((line, index) => index > start && /^ {2}\S/.test(line));
  return lines.slice(start, end < 0 ? lines.length : end).join('\n');
}

async function configurationFiles(directory) {
  const files = [];
  for (const entry of await readdir(directory, { withFileTypes: true })) {
    const child = new URL(entry.name + (entry.isDirectory() ? '/' : ''), directory);
    if (entry.isDirectory()) files.push(...await configurationFiles(child));
    else if (/\.(ini|ya?ml|json|toml|env)$/i.test(entry.name)) files.push(child);
  }
  return files;
}

// Facts that keep the vulnerable OpenFGA path out of reach: the embedded authorization is never
// configured, Grafana publishes its port only on loopback, and nginx admits only private sources.
export async function verifyOpenfgaPreconditions(root = REPOSITORY_ROOT) {
  for (const file of COMPOSE_FILES) {
    const block = serviceBlock(await readFile(new URL(file, root), 'utf8'), 'grafana');
    if (!block) throw new Error('openfga_acceptance_grafana_service_missing');
    if (FORBIDDEN_CONFIGURATION.test(block)) throw new Error('openfga_acceptance_authorization_configured');
    if (/network_mode|^\s+(published|target):/m.test(block)) throw new Error('openfga_acceptance_port_not_loopback');
    const ports = [...block.matchAll(/^\s+-\s+"?([^"\s]+)"?\s*$/gm)].map(match => match[1])
      .filter(value => /:3000(\/tcp)?$/.test(value));
    if (!ports.length || !ports.every(value => value.startsWith('127.0.0.1:')))
      throw new Error('openfga_acceptance_port_not_loopback');
  }
  for (const file of await configurationFiles(new URL(GRAFANA_CONFIG_DIRECTORY, root))) {
    if (FORBIDDEN_CONFIGURATION.test(await readFile(file, 'utf8')))
      throw new Error('openfga_acceptance_authorization_configured');
  }
  const nginxDirectory = new URL(NGINX_DIRECTORY, root);
  let productionProxies = 0;
  for (const name of (await readdir(nginxDirectory)).filter(entry => entry.endsWith('.conf'))) {
    const text = await readFile(new URL(name, nginxDirectory), 'utf8');
    const locations = [...text.matchAll(/location\s+[^{]*\{([^{}]*)\}/g)].map(match => match[1])
      .filter(body => /proxy_pass\s+http:\/\/(otziv_grafana|grafana:3000)\b/.test(body));
    if (name === PRODUCTION_NGINX_FILE) productionProxies = locations.length;
    for (const body of locations) {
      const allowed = [...body.matchAll(/^\s*allow\s+([^;\s]+)\s*;/gm)].map(match => match[1]);
      if (!/^\s*deny\s+all\s*;/m.test(body) || !allowed.length || !allowed.every(source => PRIVATE_SOURCES.has(source)))
        throw new Error('openfga_acceptance_proxy_public');
    }
  }
  if (!productionProxies) throw new Error('openfga_acceptance_proxy_missing');
}

export async function adjudicateOpenfgaRisk(report, reportBytes, grafana, {
  now = new Date(), proofRoot = PROOF_ROOT, repositoryRoot = REPOSITORY_ROOT } = {}) {
  const rawReportSha256 = sha256(reportBytes);
  const base = { schema: 'otziv-openfga-risk-acceptance-v1', rawReportSha256, decisions: [] };
  try {
    const { decision, decisionSha256 } = await loadOpenfgaDecision(proofRoot);
    const matches = matchingOpenfgaFindings(report, decision);
    if (!matches.length) return { ...base, status: 'NOT_APPLICABLE' };
    const receipt = { ...base, decisionSha256, cve: decision.cve, expiresOn: decision.expiresOn };
    if (acceptanceExpired(decision, now)) throw new Error('openfga_acceptance_expired');
    const labels = labelsOf(report);
    if (labels['org.opencontainers.image.version'] !== decision.image.productVersion ||
        (report.Metadata?.ImageID !== decision.image.imageConfigId &&
         labels[C68_OVERLAY_LABEL.name] !== C68_OVERLAY_LABEL.value)) throw new Error('openfga_acceptance_image_mismatch');
    if (grafana?.status !== 'EXACT_BINARY_FIXED_CODE_PROVEN' || grafana.rawReportSha256 !== rawReportSha256 ||
        grafana.binarySha256 !== decision.image.binarySha256) throw new Error('openfga_acceptance_binary_unproven');
    const { name, version, fixedVersion } = decision.module;
    for (const { finding } of matches) {
      if (finding.PkgName !== name || finding.InstalledVersion !== version || finding.FixedVersion !== fixedVersion ||
          finding.Severity !== decision.severity || finding.PkgIdentifier?.PURL !== `pkg:golang/${name}@${version}`)
        throw new Error('openfga_acceptance_finding_mismatch');
    }
    if (matches.length !== 1) throw new Error('openfga_acceptance_finding_mismatch');
    await verifyOpenfgaPreconditions(repositoryRoot);
    return { ...receipt, status: OPENFGA_ACCEPTED_STATUS, decisions: matches.map(({ resultIndex, findingIndex }) => ({
      resultIndex, findingIndex, cve: decision.cve, target: decision.image.binaryPath, package: name, version,
      state: decision.state, justification: decision.justification, expiresOn: decision.expiresOn,
      fixedHighOrCritical: true })) };
  } catch (error) {
    return { ...base, status: 'REJECTED',
      reason: /^openfga_acceptance_[a-z_]+$/.test(error.message) ? error.message : 'openfga_acceptance_inspection_failed' };
  }
}

export function effectiveRiskAcceptanceSummary(summary, acceptance) {
  if (acceptance?.status !== OPENFGA_ACCEPTED_STATUS) return summary;
  const count = acceptance.decisions.filter(item => item.fixedHighOrCritical).length;
  const effective = summary.effectiveBlockingFixedHighOrCritical - count;
  assert.ok(count === 1 && effective >= 0, 'openfga_acceptance_count_invalid');
  // The caller re-applies FAIL for every rejected inspection, as for the other reviewed proofs.
  return { ...summary, riskAcceptedFixedHighOrCritical: count, riskAcceptanceExpiresOn: acceptance.expiresOn,
    effectiveBlockingFixedHighOrCritical: effective, result: effective ? 'FAIL' : 'PASS' };
}
