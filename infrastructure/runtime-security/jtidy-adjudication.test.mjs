import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile, readdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { resolve } from 'node:path';
import { gunzipSync } from 'node:zlib';
import test from 'node:test';

const base = fileURLToPath(new URL('./proofs/jtidy/', import.meta.url));
const read = (path) => readFile(resolve(base, path));
const json = async (path) => JSON.parse(await read(path));
const digest = (bytes) => createHash('sha256').update(bytes).digest('hex');
const sha1 = 'e57994fdeb7077b11a8ba05c93e3cb89c3ad8ed0';
const sha256 = '7cea4360710adb44c588e13afdcdc0171fc1a3e61cc4562703ddb1f0a36f0ca4';
const cve = 'CVE-2023-34623';

const renewalBase = fileURLToPath(new URL('./proofs/jtidy-renewal-2026-12/', import.meta.url));
const renewalSha256 = '070d5ca172b5c8a94f851c35b2764fa36cc92d8c7fd64510e5f0334df620f8a0';

test('JTidy correction remains one exact archive, one advisory and an unexpired renewed date', async () => {
  const current = (await readFile(new URL('./maven-false-positives.xml', import.meta.url))).toString();
  const rules = [...current.matchAll(/<suppress(?:\s[^>]*)?>[\s\S]*?<\/suppress>/g)].map(([rule]) => rule);
  const selected = rules.filter((rule) => rule.includes(`<sha1>${sha1}</sha1>`));
  assert.equal(selected.length, 1);
  const renewalBytes = await readFile(resolve(renewalBase, 'renewal.json'));
  assert.equal(digest(renewalBytes), renewalSha256, 'changing the renewal requires a fresh review');
  const renewal = JSON.parse(renewalBytes);
  assert.equal(renewal.schema, 'otziv-jtidy-renewal-v1');
  assert.equal(renewal.advisory, cve);
  assert.deepEqual([renewal.artifact.sha1, renewal.artifact.sha256], [sha1, sha256]);
  assert.equal(renewal.parentReview.sha256, digest(await read('review.json')));
  assert.equal(renewal.parentReview.expiresAt, (await json('review.json')).expiresAt);
  for (const [path, expected] of Object.entries(renewal.evidence)) {
    assert.equal(digest(await readFile(resolve(renewalBase, path))), expected, `renewal evidence changed: ${path}`);
  }
  // The renewal was made while the original review was in force and runs for a bounded period.
  assert.ok(Date.parse(renewal.reviewedAt) < Date.parse(renewal.parentReview.expiresAt));
  assert.ok(Date.parse(renewal.expiresAt) - Date.parse(renewal.reviewedAt) <= 120 * 86_400_000);
  assert.equal(renewal.rule.until, renewal.expiresAt.slice(0, 10) + 'Z');
  assert.ok(selected[0].startsWith(`<suppress until="${renewal.rule.until}">`));
  assert.equal([...selected[0].matchAll(/<cve>/g)].length, 1);
  assert.ok(selected[0].includes(`<cve>${cve}</cve>`));
  assert.doesNotMatch(selected[0], /<(?:packageUrl|filePath|cpe|cwe|cvss\w*Below|vulnerabilityName)(?:\s|>)/);
  // Undoing exactly the renewed expiry and its one notes sentence gives back the reviewed rule.
  const original = selected[0].replace(`until="${renewal.rule.until}"`, `until="${renewal.rule.previousUntil}"`)
    .replace(renewal.rule.note, renewal.rule.previousNote);
  assert.notEqual(original, selected[0]);
  const historical = (await read('after.xml')).toString();
  // The frozen proof preserves CRLF bytes; ordinary repository XML is LF in
  // clean Linux/archive checkouts. Compare only that transport difference.
  assert.ok(historical.replaceAll('\r\n', '\n').includes(original.replaceAll('\r\n', '\n')),
    'changing the reviewed rule requires fresh proof');
  assert.ok(Date.now() < Date.parse(renewal.expiresAt), 'JTidy adjudication has expired; review required');
});

test('JTidy immutable proof inputs and outputs retain every captured byte', async () => {
  const review = await json('review.json');
  assert.equal(review.artifact.sha256, sha256);
  assert.equal(review.hosted.artifactId, 10049722566);
  assert.equal(review.hosted.downloadDigestVerified, true);
  for (const [path, expected] of Object.entries(review.files)) {
    assert.equal(digest(await read(path)), expected, `frozen evidence changed: ${path}`);
  }
});

test('JTidy raw C13 reports preserve both identical HIGH findings before adjudication', async () => {
  const review = await json('review.json');
  let pairs = 0, occurrences = 0;
  for (const report of review.hosted.reports) {
    const raw = gunzipSync(await read(report.file));
    assert.equal(digest(raw), report.rawSha256);
    for (const dependency of JSON.parse(raw).dependencies) {
      for (const vulnerability of dependency.vulnerabilities ?? []) {
        occurrences++;
        if (dependency.sha1 === sha1 && vulnerability.name === cve) {
          assert.equal(dependency.sha256, sha256);
          assert.ok(dependency.packages.some(({ id }) => id === 'pkg:maven/com.github.jtidy/jtidy@1.0.5'));
          assert.equal(vulnerability.severity, 'HIGH');
          pairs++;
        }
      }
    }
  }
  assert.equal(review.hosted.reports.length, 6);
  assert.equal(occurrences, 34);
  assert.equal(pairs, 2);
});

test('JTidy actual ODC13 evidence covers full raw records and counterexamples', async () => {
  const result = await json('selector-result.json');
  assert.equal(result.result, 'PASS');
  assert.equal(result.checks, 94);
  assert.equal(result.engineJar, 'dependency-check-core-13.0.0.jar');
  assert.equal(result.beforeXmlSha256, digest(await read('before.xml')));
  assert.equal(result.afterXmlSha256, digest(await read('after.xml')));
  assert.equal(result.artifactSha256, sha256);
  assert.equal(result.rawOccurrences, 34);
  assert.equal(result.correctedOccurrences, 2);
  assert.equal(result.reports.length, 6);
  assert.equal(result.reports.reduce((sum, report) => sum + report.correctedOccurrences, 0), 2);
  assert.equal(result.reports.reduce((sum, report) => sum + report.highCriticalAfter, 0), 0);
  assert.deepEqual(result.sourcesTested, ['NVD', 'OSSINDEX']);
  assert.deepEqual(result.negativeCases, ['other CVE', 'altered actual JAR same PURL', 'old r938', 'other version', 'missing artifact/hash', 'expired rule']);
  assert.equal(result.providerCalls, 0);
  assert.equal(result.fullAudit, false);
});

test('JTidy fresh exact-binary runtime controls distinguish vulnerable and fixed HTML parsing', async () => {
  const executions = await json('execution-records.json');
  for (const record of executions) {
    assert.equal(record.exitCode, record.expectedExitCode, record.label);
    assert.equal(digest(await read(`runtime-logs/${record.label}.stdout.log`)), record.stdoutSha256);
    assert.equal(digest(await read(`runtime-logs/${record.label}.stderr.log`)), record.stderrSha256);
  }
  assert.equal(executions.find(({ label }) => label === 'r938-excessive').exitCode, 42);
  assert.equal(executions.find(({ label }) => label === '1.0.5-excessive').exitCode, 0);
  for (const version of ['r938', '1.0.5']) {
    assert.match((await read(`runtime-logs/${version}-ordinary.stdout.log`)).toString(), /PASS ordinary HTML preserved/);
  }
  assert.match((await read('runtime-logs/1.0.5-excessive.stdout.log')).toString(), /PASS controlled excessive-nesting rejection/);
  assert.match((await read('runtime-logs/r938-excessive.stdout.log')).toString(), /StackOverflowError/);
});

test('JTidy source and actual bytecode prove the HTML guard without a blanket XML claim', async () => {
  const source = (await read('primary/ParserImpl.java')).toString();
  assert.equal(digest(await read('primary/ParserImpl.java')), 'd67018876a982190a67ff949c844f8f80f0c1e16a3617319e68961b2a7fa7db0');
  assert.match(source, /MAX_NESTING_LEVEL = 1000/);
  assert.match(source, /if \(nestingLevel > MAX_NESTING_LEVEL\)[\s\S]{0,70}throw new ExcessiveNesting/);
  assert.match(source, /node\.tag\.getParser\(\)\.parse\(lexer, node, mode, nestingLevel \+ 1\)/);
  assert.match((await read('1.0.5-ParserImpl.javap.txt')).toString(), /sipush\s+1000[\s\S]{0,200}org\/w3c\/tidy\/ExcessiveNesting/);
  assert.doesNotMatch((await read('r938-ParserImpl.javap.txt')).toString(), /ExcessiveNesting/);
  const readme = (await read('README.md')).toString();
  assert.match(readme, /parseXMLElement/);
  assert.match(readme, /XML safety[\s\S]{0,100}not established/);
  assert.equal((await readdir(resolve(base, 'raw-c13'))).length, 6);
});
