import { reviewCurrentImage as adjudicateC72 } from './postgres-c72-scope.mjs';
import { C72_LABEL } from './postgres-c72-adjudication.mjs';
import { adjudicateC71, C71_LABEL } from './postgres-c71-adjudication.mjs';
import { copyFile, mkdtemp, mkdir, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { basename, dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { run, startProcess } from '../recovery/process.mjs';
import { assertLocalDocker } from '../recovery/drill.mjs';
import { buildTriage } from './triage-report.mjs';
import { adjudicateGrafanaImage } from './grafana-tempo-adjudication.mjs';
import { adjudicateOpenfgaRisk } from './grafana-openfga-acceptance.mjs';
import { adjudicateOwnerAcceptances } from './owner-risk-acceptances.mjs';
import { adjudicateAlloyImage, adjudicatePostgresImage } from './ssl-refresh.mjs';
import { adjudicateAlloyC43Image, C43_ALLOY_PROOF_LABEL } from './alloy-c43-adjudication.mjs';
import { adjudicatePostgresGosu } from './postgres-gosu-adjudication.mjs';
import { adjudicatePostgresC36Image } from './postgres-c36-adjudication.mjs';
import { adjudicatePostgresC51Image, C51_POSTGRES_PROOF_LABEL } from './postgres-c51-adjudication.mjs';
import { adjudicateC54 } from './postgres-c54-adjudication.mjs';
import { adjudicateC58 } from './postgres-c58-adjudication.mjs';
import { adjudicateC64, C64_LABEL } from './postgres-c64-quic-extension.mjs';
// C69 scans apply the PostgreSQL review renewal of 2026-12-05 to the unchanged C69 adjudication.
import { adjudicateC69, C69_LABEL } from './postgres-review-renewal.mjs';
import { combinedScanSummary } from './scan-verdict.mjs';

export const TRIVY_IMAGE = 'aquasec/trivy@sha256:62b1e65e8869bc4b4c6aa4fa2b21595256c7c2f6018a9d9ad61caf87187c1969'; // 0.74.0

export function scannerTimeout(timeoutMinutes = 20) {
  if (![20, 45].includes(timeoutMinutes)) throw new Error('scanner_timeout_invalid');
  return { trivy: `${timeoutMinutes}m`, processMs: timeoutMinutes * 60_000 + 100_000 };
}

export function scannerUserArguments(platform = process.platform, uid = process.getuid?.(), gid = process.getgid?.()) {
  // A root process without DAC_OVERRIDE cannot write a runner-owned 0755 bind.
  // Match the owner of mkdtemp on POSIX; Windows Docker mounts use their own ACL mapping.
  if (platform === 'win32') return [];
  if (!Number.isSafeInteger(uid) || uid < 0 || !Number.isSafeInteger(gid) || gid < 0) {
    throw new Error('scanner_local_identity_missing');
  }
  return ['--user', `${uid}:${gid}`];
}

export function summarizeReport(report, requireJava = false) {
  if (!Array.isArray(report.Results) || !report.Results.length) throw new Error('scanner_no_supported_artifacts');
  if (requireJava && !report.Results.some(result => ['jar', 'pom'].includes(result.Type))) throw new Error('scanner_java_artifact_missing');
  const findings = report.Results.flatMap(result => result.Vulnerabilities || []);
  return { schema: 'otziv-vulnerability-scan-v1', artifactCount: report.Results.length,
    high: findings.filter(item => item.Severity === 'HIGH').length,
    critical: findings.filter(item => item.Severity === 'CRITICAL').length,
    unfixedHighOrCritical: findings.filter(item => ['HIGH', 'CRITICAL'].includes(item.Severity) && !item.FixedVersion).length,
    blockingFixedHighOrCritical: findings.filter(item => ['HIGH', 'CRITICAL'].includes(item.Severity) && item.FixedVersion).length };
}

export async function scan(kind, source, output, { timeoutMinutes = 20 } = {}) {
  if (!['image', 'java'].includes(kind)) throw new Error('scanner_mode_invalid');
  const timeout = scannerTimeout(timeoutMinutes);
  await assertLocalDocker();
  const destination = resolve(output);
  const userArguments = scannerUserArguments();
  await mkdir(dirname(destination), { recursive: true });
  const local = await mkdtemp(join(tmpdir(), 'otziv-scan-'));
  try {
    const input = join(local, 'input'), cache = join(local, 'cache'), results = join(local, 'results'), scratch = join(local, 'scratch');
    await Promise.all([input, cache, results, scratch].map(path => mkdir(path)));
    let immutableImageId;
    if (kind === 'image') {
      const inspected = JSON.parse(await run('docker', ['image', 'inspect', source]));
      immutableImageId = inspected[0]?.Id;
      if (!/^sha256:[a-f0-9]{64}$/.test(immutableImageId || '')) throw new Error('scanner_image_identity_missing');
      await run('docker', ['save', '--output', join(input, 'image.tar'), immutableImageId], { timeoutMs: 300_000 });
    }
    else {
      const jars = (await readdir(source)).filter(name => name.endsWith('.jar'));
      if (!jars.length) throw new Error('packaged_maven_jar_missing');
      for (const jar of jars) await copyFile(join(source, jar), join(input, basename(jar)));
    }
    // Scan an exported image, never expose the Docker socket to a third-party scanner.
    const scanner = startProcess('docker', ['run', '--rm', ...userArguments, '--read-only', '--cap-drop=ALL', '--security-opt=no-new-privileges:true',
      '--tmpfs', '/tmp:rw,nosuid,size=512m', '--memory', '2g', '--pids-limit', '256',
      '--mount', `type=bind,source=${input},target=/input,readonly`,
      '--mount', `type=bind,source=${cache},target=/cache`,
      // Java DB alone exceeds 900 MiB compressed; keep bounded-lifetime scratch on disk,
      // not in a small /tmp tmpfs that can fail before any JAR is analyzed.
      '--mount', `type=bind,source=${scratch},target=/scratch`, '--env', 'TMPDIR=/scratch',
      '--mount', `type=bind,source=${results},target=/results`, TRIVY_IMAGE,
      // JAR analysis is intentionally enabled only in Trivy's post-build rootfs/image mode.
      kind === 'image' ? 'image' : 'rootfs', '--cache-dir', '/cache', '--timeout', timeout.trivy,
      '--scanners', 'vuln', '--ignorefile', '/dev/null', '--list-all-pkgs', '--format', 'json', '--output', '/results/report.json',
      ...(kind === 'image' ? ['--input', '/input/image.tar'] : ['--pkg-types', 'library', '/input'])], { timeoutMs: timeout.processMs });
    // Only this scanner receives no secrets or host environment. Keep bounded diagnostic
    // evidence for DB, archive and resource failures; recovery subprocess logging stays private.
    let diagnostic = '';
    scanner.child.stderr.on('data', chunk => { diagnostic = (diagnostic + chunk.toString('utf8')).slice(-512_000); });
    scanner.collect(); scanner.child.stdin.end();
    try { await scanner.completed; }
    finally { await writeFile(destination.replace(/\.json$/, '') + '.scanner.log', diagnostic); }
    const reportBytes = await readFile(join(results, 'report.json'));
    const report = JSON.parse(reportBytes);
    await copyFile(join(results, 'report.json'), destination);
    const summary = summarizeReport(report, kind === 'java');
    await writeFile(destination.replace(/\.json$/, '') + '.triage.json', JSON.stringify(buildTriage(report, reportBytes), null, 2) + '\n');
    await run('docker', ['run', '--rm', ...userArguments, '--network', 'none', '--read-only', '--cap-drop=ALL', '--security-opt=no-new-privileges:true',
      '--tmpfs', '/tmp:rw,nosuid,size=128m', '--memory', '1g', '--pids-limit', '128',
      '--mount', `type=bind,source=${results},target=/results`, TRIVY_IMAGE,
      'convert', '--format', 'cyclonedx', '--output', '/results/sbom.cdx.json', '/results/report.json'], { timeoutMs: 120_000 });
    const sbom = JSON.parse(await readFile(join(results, 'sbom.cdx.json'), 'utf8'));
    if (sbom.bomFormat !== 'CycloneDX' || !sbom.components?.length) throw new Error('scanner_sbom_missing_components');
    await copyFile(join(results, 'sbom.cdx.json'), destination.replace(/\.json$/, '') + '.sbom.cdx.json');
    // Preserve ALL findings above. The automatic remediation gate blocks actionable fixes;
    // unresolved vendor findings remain explicit release risks, never implicit exemptions.
    const adjudication = kind === 'image' ? await adjudicateGrafanaImage(report, reportBytes, immutableImageId, scratch) : null;
    // Only the owner's dated acceptance of one OpenFGA finding in the proven C55 Grafana binary.
    const openfga = kind === 'image' ? await adjudicateOpenfgaRisk(report, reportBytes, adjudication) : null;
    // Only the owner's dated acceptances of 2026-12-03: npm's bundled tar in the development Node
    // image and the OpenTelemetry receivers of Tempo and Alloy, with their exposure rechecked.
    const owner = kind === 'image' ? await adjudicateOwnerAcceptances(report, reportBytes) : null;
    const alloyProofLabel = report.Metadata?.ImageConfig?.config?.Labels?.['com.otziv.security.proof'];
    const alloy = kind === 'image' ? await ([C43_ALLOY_PROOF_LABEL, 'alloy-daemon-c55', 'alloy-daemon-c71', 'alloy-daemon-c72'].includes(alloyProofLabel)
      ? adjudicateAlloyC43Image(report, reportBytes, immutableImageId, scratch)
      : adjudicateAlloyImage(report, reportBytes, immutableImageId, scratch)) : null;
    const postgresC36 = alloyProofLabel === 'postgres-c36-gosu-go1273';
    const postgresC51 = alloyProofLabel === C51_POSTGRES_PROOF_LABEL;
    const postgresC58 = alloyProofLabel === 'postgres-c58-gosu-go1274';
    const postgresC64 = alloyProofLabel === C64_LABEL;
    const postgresC72 = alloyProofLabel === C72_LABEL;
    const postgresC71 = alloyProofLabel === C71_LABEL;
    const postgresC69 = alloyProofLabel === C69_LABEL;
    const postgresC54 = alloyProofLabel === 'postgres-17.12';
    const postgres = kind === 'image' ? await (postgresC72
      ? adjudicateC72(report, reportBytes, immutableImageId, scratch)
      : postgresC71
      ? adjudicateC71(report, reportBytes, immutableImageId, scratch)
      : postgresC69
      ? adjudicateC69(report, reportBytes, immutableImageId, scratch)
      : postgresC64
      ? adjudicateC64(report, reportBytes, immutableImageId, scratch)
      : postgresC58
      ? adjudicateC58(report, reportBytes, immutableImageId, scratch)
      : postgresC54
      ? adjudicateC54(report, reportBytes, immutableImageId, scratch)
      : postgresC51
      ? adjudicatePostgresC51Image(report, reportBytes, immutableImageId, scratch)
      : postgresC36
        ? adjudicatePostgresC36Image(report, reportBytes, immutableImageId, scratch)
        : adjudicatePostgresImage(report, reportBytes, immutableImageId, scratch)) : null;
    const gosu = kind === 'image' && !postgresC36 && !postgresC51 && !postgresC54 && !postgresC58 && !postgresC64 && !postgresC69 && !postgresC71 && !postgresC72
      ? await adjudicatePostgresGosu(report, reportBytes, immutableImageId, scratch, postgres) : null;
    for (const receipt of [alloy, postgres]) if (receipt?.sslRefresh) {
      await copyFile(join(scratch, receipt.sslRefresh.component + '-runtime-refresh.json.gz'),
        destination.replace(/\.json$/, '') + '.runtime-refresh.json.gz');
    }
    if (postgresC36 && postgres?.runtimeProofSha256) {
      await copyFile(join(scratch, 'postgres-runtime-c36.json.gz'),
        destination.replace(/\.json$/, '') + '.runtime-c36.json.gz');
    }
    if (postgresC58 && postgres?.runtimeProofSha256) {
      await copyFile(join(scratch, 'postgres-runtime-c58.json.gz'),
        destination.replace(/\.json$/, '') + '.runtime-c58.json.gz');
    }
    if (postgresC64 && postgres?.runtimeProofSha256) {
      await copyFile(join(scratch, 'postgres-runtime-c64.json.gz'),
        destination.replace(/\.json$/, '') + '.runtime-c64.json.gz');
    }
    if (postgresC72 && postgres?.runtimeProofSha256) {
      await copyFile(join(scratch, 'postgres-runtime-c72.json.gz'),
        destination.replace(/\.json$/, '') + '.runtime-c72.json.gz');
    }
    if (postgresC71 && postgres?.runtimeProofSha256) {
      await copyFile(join(scratch, 'postgres-runtime-c71.json.gz'),
        destination.replace(/\.json$/, '') + '.runtime-c71.json.gz');
    }
    if (postgresC69 && postgres?.runtimeProofSha256) {
      await copyFile(join(scratch, 'postgres-runtime-c69.json.gz'),
        destination.replace(/\.json$/, '') + '.runtime-c69.json.gz');
    }
    if (postgresC54 && postgres?.runtimeProofSha256) {
      await copyFile(join(scratch, 'postgres-runtime-c54.json.gz'),
        destination.replace(/\.json$/, '') + '.runtime-c54.json.gz');
    }
    if (postgresC51 && postgres?.runtimeProofSha256) {
      await copyFile(join(scratch, 'postgres-runtime-c51.json.gz'),
        destination.replace(/\.json$/, '') + '.runtime-c51.json.gz');
    }
    if (adjudication) await writeFile(destination.replace(/\.json$/, '') + '.adjudications.json',
      JSON.stringify({ ...adjudication, alloy, ...(postgres?.status !== 'NOT_APPLICABLE' && postgres ? { postgres } : {}), ...(gosu ? { gosu } : {}),
        ...(openfga?.status !== 'NOT_APPLICABLE' && openfga ? { openfga } : {}),
        ...(owner?.status !== 'NOT_APPLICABLE' && owner ? { owner } : {}) }, null, 2) + '\n');
    return { ...combinedScanSummary(summary, { grafana: adjudication, alloy, postgres, gosu, openfga, owner }),
      scannerImage: TRIVY_IMAGE };
  } finally {
    // local is the exact fresh directory returned by mkdtemp, never a configured parent.
    await rm(local, { recursive: true, force: true });
  }
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  try {
    if (process.argv.length !== 5) throw new Error('usage_scan_kind_source_output');
    const result = await scan(...process.argv.slice(2));
    console.log(JSON.stringify(result)); if (result.result !== 'PASS') process.exitCode = 1;
  } catch (error) {
    console.error(JSON.stringify({ result: 'FAIL', code: /^[a-z_]+$/.test(error.message || '') ? error.message : 'scan_failed' }));
    process.exitCode = 1;
  }
}
