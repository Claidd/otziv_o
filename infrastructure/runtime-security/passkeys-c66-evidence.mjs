// Verify the collected proofs and print a candidate index entry. Deployment pins are managed separately.
import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { basename, dirname } from 'node:path';
import { gunzipSync } from 'node:zlib';
import { hash } from './ssl-refresh.mjs';
import { createEvidenceReader, validateActivation } from './reviewed-image-defaults.mjs';
import { proof, manifest, replaySources, inspectionSources } from './passkeys-c66-activation.mjs';

assert.equal(process.argv.length, 2, 'run_from_repository_root_after_collecting_public_proofs');
const root = 'infrastructure/runtime-security/';
const read = await createEvidenceReader(process.cwd());
const publicationPath = proof + 'publication/publication.json';
const anonymousPath = proof + 'anonymous/anonymous-download.json';
const publication = JSON.parse(await read(publicationPath));
assert.equal(publication.manifestSet, 'c66-keycloak');
const files = {};
const staged = new Map();
async function evidence(path) {
  const bytes = await read(proof + path);
  files[path] = hash(bytes);
  return bytes;
}
const runtime = JSON.parse(gunzipSync(await evidence('inspection/runtime.json.gz')));
const replay = JSON.parse(await evidence('rehearsal/replay.json'));
for (const [names, observed, prefix] of [[inspectionSources, runtime.sources, root], [replaySources, replay.sources, '']]) {
  for (const name of names) {
    const bytes = await readFile(prefix + name);
    const digest = hash(bytes);
    assert.equal(digest, observed[name], 'executed_source_differs:' + name);
    const target = 'executed/' + basename(name) + '.txt';
    files[target] = digest;
    staged.set(proof + target, bytes);
  }
}
const json = data => Buffer.from(JSON.stringify(data, null, 2) + '\n');
const acceptance = json({schema: 'otziv-passkey-c66-acceptance-v1', result: 'PASS', reference: publication.reference,
  imageConfigId: publication.imageId, files});
const accepted = {path: proof + 'acceptance.json', sha256: hash(acceptance)};
staged.set(accepted.path, acceptance);
const document = async path => ({path, sha256: hash(await read(path))});
const entry = {component: 'keycloak', reference: publication.reference, commit: publication.commit,
  run: publication.run, attempt: publication.attempt, manifest: await document(manifest),
  publication: await document(publicationPath), anonymous: await document(anonymousPath),
  passkeyRefreshAcceptance: accepted, migrationAcceptance: accepted};
const baseline = await read(root + 'reviewed-images.json');
await validateActivation(JSON.parse(baseline).images.find(image => image.component === 'keycloak'), entry, baseline,
  path => staged.get(path) ?? read(path));
for (const [path, bytes] of staged) {
  await mkdir(dirname(path), {recursive: true});
  await writeFile(path, bytes);
}
console.log(JSON.stringify(entry, null, 2));
