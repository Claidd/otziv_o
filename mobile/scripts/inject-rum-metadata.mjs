import { readFileSync, writeFileSync } from 'node:fs';

const file = argument('--file');
const revision = (process.env.OTZIV_GIT_REVISION ?? 'unknown').trim().toLowerCase();
const sampleRate = normalizedSampleRate(process.env.OTZIV_RUM_SAMPLE_RATE ?? '0');
const backgroundRefresh = normalizedBoolean(
  process.env.OTZIV_MANAGER_CONTROL_BACKGROUND_REFRESH ?? 'false',
  'OTZIV_MANAGER_CONTROL_BACKGROUND_REFRESH'
);

if (revision !== 'unknown' && !/^[0-9a-f]{40}$/.test(revision)) {
  fail('OTZIV_GIT_REVISION must be the exact 40-character Git SHA.');
}
if (Number(sampleRate) > 0 && revision === 'unknown') {
  fail('Sampled RUM builds require an exact Git SHA.');
}

let html = readFileSync(file, 'utf8');
html = replaceMeta(html, 'otziv-rum-sample-rate', sampleRate);
html = replaceMeta(html, 'otziv-build-sha', revision);
html = replaceMeta(html, 'otziv-manager-control-background-refresh', backgroundRefresh);
writeFileSync(file, html, 'utf8');

const verified = readFileSync(file, 'utf8');
assertMeta(verified, 'otziv-rum-sample-rate', sampleRate);
assertMeta(verified, 'otziv-build-sha', revision);
assertMeta(verified, 'otziv-manager-control-background-refresh', backgroundRefresh);

function argument(name) {
  const index = process.argv.indexOf(name);
  if (index < 0 || !process.argv[index + 1]) fail(`Missing ${name}.`);
  return process.argv[index + 1];
}

function normalizedSampleRate(raw) {
  const value = raw.trim();
  if (!/^(?:0(?:\.\d{1,3})?|0\.1(?:0{0,2})?|0)$/.test(value)) {
    fail('OTZIV_RUM_SAMPLE_RATE must be a decimal between 0 and 0.1.');
  }
  const numeric = Number(value);
  if (!Number.isFinite(numeric) || numeric < 0 || numeric > 0.1) {
    fail('OTZIV_RUM_SAMPLE_RATE must be between 0 and 0.1.');
  }
  return String(numeric);
}

function normalizedBoolean(raw, name) {
  const value = raw.trim().toLowerCase();
  if (value !== 'true' && value !== 'false') fail(`${name} must be true or false.`);
  return value;
}

function replaceMeta(html, name, value) {
  const pattern = new RegExp(`<meta name="${name}" content="[^"]*">`, 'g');
  const matches = html.match(pattern) ?? [];
  if (matches.length !== 1) fail(`Expected exactly one ${name} meta tag.`);
  return html.replace(pattern, `<meta name="${name}" content="${value}">`);
}

function assertMeta(html, name, value) {
  if (!html.includes(`<meta name="${name}" content="${value}">`)) {
    fail(`Built HTML does not contain verified ${name} metadata.`);
  }
}

function fail(message) {
  throw new Error(message);
}
