import test from 'node:test';
import assert from 'node:assert/strict';
import {
  createEvidenceReader, validateAlloyC43ActivationScan, validateGrafanaC43ActivationScan,
} from './reviewed-image-defaults.mjs';

const read = await createEvidenceReader(process.cwd());

async function replay(component, verify, tamper) {
  const folder = 'infrastructure/runtime-security/proofs/c72-' + component + '/publication/';
  const file = folder + 'publication.json';
  const publication = JSON.parse(await read(file));
  assert.equal(publication.manifestSet, 'c72-' + component);
  await verify(publication, file, async path => {
    const bytes = await read(path);
    if (!tamper || path !== folder + 'vulnerabilities.adjudications.json') return bytes;
    const receipt = JSON.parse(bytes);
    tamper(receipt);
    return Buffer.from(JSON.stringify(receipt));
  }, 'c72');
}

test('C72 Alloy requires a fresh package closure and no linked daemon functions', async () => {
  const verify = tamper => replay('alloy', validateAlloyC43ActivationScan, tamper);
  await verify();
  await assert.rejects(verify(r => { r.alloy.daemonFunctions = 1; }), /daemon_functions/);
  await assert.rejects(verify(r => { r.alloy.daemonPackages = 1; }), /daemon_packages/);
});

test('C72 Grafana requires its own binary and source review', async () => {
  const verify = tamper => replay('grafana', validateGrafanaC43ActivationScan, tamper);
  await verify();
  await assert.rejects(verify(r => { r.reviewSha256 = '0'.repeat(64); }), /review_changed/);
  await assert.rejects(verify(r => { r.binarySha256 = '0'.repeat(64); }), /binary/);
});
