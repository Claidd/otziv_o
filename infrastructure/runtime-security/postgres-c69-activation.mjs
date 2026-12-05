import assert from 'node:assert/strict';
import {hash} from './postgres-c51-adjudication.mjs';
import {C69_PARENT as PARENT, C69_PARENT_CONFIG as PARENT_ID} from './postgres-c69-adjudication.mjs';
// The C69 receipt and its C64 lineage replay under the PostgreSQL review renewal of 2026-12-05.
import {c69Receipt, verifyRenewedActiveImage, withPostgresReviewRenewal} from './postgres-review-renewal.mjs';
import {C48_KEYCLOAK_REFERENCE, C48_KEYCLOAK_CONFIG, C51_REQUIRED_CHECKS,
  validatePostgresRehearsal} from './postgres-c51-activation.mjs';
import {validateC64Transition} from './postgres-c64-activation.mjs';
import {validateC66Acceptance, manifest as passkeyManifest} from './passkeys-c66-activation.mjs';
import {buildTriage} from './triage-report.mjs';
import {combinedScanSummary} from './scan-verdict.mjs';
import {summarizeReport, TRIVY_IMAGE} from './scan.mjs';

const source = 'infrastructure/runtime-security/';
const proof = source+'proofs/c69-postgres/';
const directory = proof+'publication/';
const parentHash = '21eef040c998f4c9226de82cd3c03a5df2d8aa5a5dfa755664174107147b1fd1';
// The active C66 issuer (passkeys) is held constant by the C69 rehearsal.
export const C66_KEYCLOAK_REFERENCE = 'ghcr.io/claidd/otziv-security@sha256:5e37da651f007340a46d21f2e0a3d719f90c030890140bfbe1546670443299c2';
export const C66_KEYCLOAK_CONFIG = 'sha256:41dd58dcb9f4efd361de01bd173724301ecc22a21fed5b7924a6bc9a4e3103b7';
const transition = {generation:'c69',source:PARENT,sourceConfig:PARENT_ID,sourceVersion:'17.12',targetVersion:'17.12',
  checks:[...C51_REQUIRED_CHECKS,'server_version_unchanged','postgres_indexes_valid'],
  issuer:{reference:C66_KEYCLOAK_REFERENCE,config:C66_KEYCLOAK_CONFIG}};
const executed = ['postgres-c69-inspection.py','postgres-c64-inspection.py','postgres-c58-inspection.py','ssl-refresh-inspection.py',
  'postgres-c69-adjudication.mjs','postgres-c69-rehearsal.py','postgres-c69-capture-window.py','builds/c69-postgres/Dockerfile',
  'builds/c69-postgres/update-status.mjs','c69-postgres-os-packages.json'].map(p=>source+p);

export async function validateC69Scan(publication,path,read) {
  assert.deepEqual([publication.component,publication.manifestSet,path],['postgres','c69-postgres',directory+'publication.json']);
  const [rawBytes,receiptBytes,triageBytes,configBytes,runtimeBytes] = await Promise.all([
    'vulnerabilities.json','vulnerabilities.adjudications.json','vulnerabilities.triage.json',
    'registry-amd64-config.json','vulnerabilities.runtime-c69.json.gz'].map(file=>read(directory+file)));
  const config = JSON.parse(configBytes), raw = JSON.parse(rawBytes), receipt = JSON.parse(receiptBytes);
  assert.equal('sha256:'+hash(configBytes),publication.imageId);
  assert.equal(raw.Metadata.ImageID,publication.imageId);
  assert.deepEqual(raw.Metadata.ImageConfig.rootfs,config.rootfs);
  assert.equal(raw.Metadata.ImageConfig.config.Labels['com.otziv.publication.revision'],publication.commit);
  assert.deepEqual(JSON.parse(triageBytes),buildTriage(raw,rawBytes));
  for (const other of [receipt,receipt.alloy]) {
    assert.equal(other.status,'NOT_APPLICABLE');
    assert.deepEqual(other.decisions,[]);
    assert.equal(other.rawReportSha256,hash(rawBytes));
    assert.equal(other.imageConfigId,publication.imageId);
    assert.equal(other.rawReportModified,false);
  }
  assert.equal(receipt.gosu,undefined);
  assert.ok([publication.imageId,publication.reference.split('@')[1]].includes(receipt.postgres?.immutableImageId));
  const postgres = await c69Receipt(raw,rawBytes,receipt.postgres.immutableImageId,runtimeBytes,publication.commit);
  assert.deepEqual(receipt.postgres,postgres);
  const security = {...combinedScanSummary(summarizeReport(raw),{grafana:receipt,alloy:receipt.alloy,postgres}),scannerImage:TRIVY_IMAGE};
  assert.deepEqual(publication.security,security);
  assert.deepEqual([security.result,security.effectiveBlockingFixedHighOrCritical,security.unresolvedRiskReview],['PASS',0,'NONE']);
}

export async function validateC69Acceptance(entry,read) {
  const bound = entry.postgresC69Acceptance;
  assert.deepEqual([entry.component,entry.manifest?.path,bound?.path],['postgres',source+'reviewed-images-c69-postgres.json',proof+'acceptance.json']);
  assert.deepEqual(entry.databaseTransition,bound);
  const bytes = await read(bound.path);
  assert.equal(hash(bytes),bound.sha256);
  const accepted = JSON.parse(bytes);
  assert.deepEqual([accepted.schema,accepted.result,accepted.parentReference,accepted.parentConfigId],
    ['otziv-postgres-c69-acceptance-v1','PASS',PARENT,PARENT_ID]);
  const publication = JSON.parse(await read(entry.publication.path));
  for (const key of ['reference','commit','run','attempt']) {
    assert.equal(accepted[key],entry[key]);
    assert.equal(accepted[key],publication[key]);
  }
  assert.equal(accepted.imageConfigId,publication.imageId);
  assert.deepEqual(accepted.pair,{postgres:{reference:entry.reference,imageConfigId:publication.imageId},
    keycloak:{reference:C66_KEYCLOAK_REFERENCE,imageConfigId:C66_KEYCLOAK_CONFIG}});
  assert.equal(accepted.runtimePath,directory+'vulnerabilities.runtime-c69.json.gz');
  for (const [key,file] of Object.entries({capturePath:'capture',replayPath:'replay',captureWindowPath:'capture-window'}))
    assert.equal(accepted[key],proof+'rehearsal/'+file+'.json');
  for (const path of [entry.publication.path,accepted.runtimePath,accepted.capturePath,accepted.replayPath,accepted.captureWindowPath,
    ...['vulnerabilities.json','vulnerabilities.adjudications.json','vulnerabilities.triage.json','registry-amd64-config.json'].map(n=>directory+n)])
    assert.ok(accepted.files?.[path],path);
  for (const path of executed) assert.ok(accepted.executedSources?.[path],path);
  for (const [path,sha] of Object.entries({...accepted.files,...accepted.executedSources})) {
    assert.ok(path.startsWith(source) && !/[\\:]/.test(path) && path.split('/').every(p=>p && p!=='.' && p!=='..'));
    assert.equal(hash(await read(path)),sha,'postgres_c69_evidence_changed:'+path);
  }
  await validateC69Scan(publication,entry.publication.path,read);
  const renewed = await verifyRenewedActiveImage(read);
  assert.deepEqual([renewed.reference,renewed.imageConfigId],[entry.reference,accepted.imageConfigId],'postgres_c69_renewal_image');
  await validatePostgresRehearsal(accepted,read,transition);
  return accepted;
}

export async function validateC69Transition(entry,image,read) {
  const accepted = await validateC69Acceptance(entry,read);
  const bytes = await read(source+'c69-postgres-parent.json');
  assert.equal(hash(bytes),parentHash);
  const parent = await withPostgresReviewRenewal(() => validateC64Transition(JSON.parse(bytes),image,read));
  assert.equal(parent.postgresReference,PARENT);
  assert.equal(parent.postgresConfigId,PARENT_ID);
  return {...parent,postgresReference:entry.reference,postgresConfigId:accepted.imageConfigId,
    postgresC69Acceptance:entry.postgresC69Acceptance,ordinaryDeploymentUpgradeAuthorized:false};
}

// C66 was accepted with C64; C69 was rehearsed with that very C66 issuer.
export async function coupleC69WithC66(readiness, entry, read, validateParent) {
  assert.equal(readiness?.postgresC69Acceptance?.path,proof+'acceptance.json','c69_requires_accepted_c69');
  assert.match(readiness.postgresC69Acceptance.sha256||'',/^[a-f0-9]{64}$/);
  assert.deepEqual(readiness.postgresC51Pair,{keycloakReference:C48_KEYCLOAK_REFERENCE,keycloakConfigId:C48_KEYCLOAK_CONFIG});
  assert.equal(readiness.ordinaryDeploymentUpgradeAuthorized,false);
  assert.equal(entry?.manifest?.path,passkeyManifest,'c69_requires_c66_issuer');
  const publication = JSON.parse(await read(entry.publication.path));
  const accepted = await validateC66Acceptance(entry,publication,read,validateParent);
  assert.deepEqual([publication.reference,accepted.imageConfigId],[C66_KEYCLOAK_REFERENCE,C66_KEYCLOAK_CONFIG]);
  return {...readiness,requiredKeycloakReference:publication.reference,requiredKeycloakConfigId:accepted.imageConfigId,
    acceptancePath:entry.migrationAcceptance.path,proofSha256:entry.migrationAcceptance.sha256};
}
