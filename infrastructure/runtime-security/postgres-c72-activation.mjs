import {C72_PARENT as PARENT, C72_PARENT_CONFIG as PARENT_ID} from './postgres-c72-adjudication.mjs';
import {validateC71Transition,coupleC71} from './postgres-c71-activation.mjs';
import {withPostgresReviewRenewal} from './postgres-review-renewal.mjs';
import {C51_REQUIRED_CHECKS,validatePostgresRehearsal} from './postgres-c51-activation.mjs';
import assert from 'node:assert/strict';
import {hash} from './postgres-c51-adjudication.mjs';
import {c72Receipt} from './postgres-c72-adjudication.mjs';
import {buildTriage} from './triage-report.mjs';
import {combinedScanSummary} from './scan-verdict.mjs';
import {summarizeReport, TRIVY_IMAGE} from './scan.mjs';

const source = 'infrastructure/runtime-security/';
const proof = source+'proofs/c72-postgres/';
const directory = proof+'publication/';
const parentHash = 'c936a1b2a7e464157ddf18f7fd1d6438048cc3230d1749def2f40467a5c7560a';
const issuerParentHash = 'dfce62a6765974ed13c39472257dd69c80742798ff83aace0d228daa6c71c470';
const issuer = {reference:'ghcr.io/claidd/otziv-security@sha256:df30b76360ce8b273f7076a7ff3f545895daf01a57be017ee4e4fdddd1182fe7',config:'sha256:be0cd957413280161a0d3550ae00a6c92490344d47718076497be35c2984d9a0'};
const transition = {generation:'c72',source:PARENT,sourceConfig:PARENT_ID,sourceVersion:'17.12',targetVersion:'17.12',
  checks:[...C51_REQUIRED_CHECKS,'server_version_unchanged','postgres_indexes_valid'],issuer};
const executed = [
  "postgres-c69-inspection.py",
  "postgres-c64-inspection.py",
  "postgres-c58-inspection.py",
  "ssl-refresh-inspection.py",
  "postgres-c72-adjudication.mjs",
  "postgres-c72-rehearsal.py",
  "postgres-c72-capture-window.py",
  "builds/c72-postgres/Dockerfile"
].map(p=>source+p);
const issuerSources = [
  "builds/c71-keycloak/Dockerfile",
  "passkeys-c66-inspection.py",
  "apt-c48-inspection.py",
  "c72-keycloak-parent.json"
].map(p=>source+p);

export async function validateC72Scan(publication,path,read) {
  assert.deepEqual([publication.component,publication.manifestSet,path],['postgres','c72-postgres',directory+'publication.json']);
  const [rawBytes,receiptBytes,triageBytes,configBytes,runtimeBytes] = await Promise.all([
    'vulnerabilities.json','vulnerabilities.adjudications.json','vulnerabilities.triage.json',
    'registry-amd64-config.json','vulnerabilities.runtime-c72.json.gz'].map(file=>read(directory+file)));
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
  const postgres = await c72Receipt(raw,rawBytes,receipt.postgres.immutableImageId,runtimeBytes,publication.commit);
  assert.deepEqual(receipt.postgres,postgres);
  const security = {...combinedScanSummary(summarizeReport(raw),{grafana:receipt,alloy:receipt.alloy,postgres}),scannerImage:TRIVY_IMAGE};
  assert.deepEqual(publication.security,security);
  assert.deepEqual([security.result,security.effectiveBlockingFixedHighOrCritical,security.unresolvedRiskReview],['PASS',0,'NONE']);
}
export async function validateC72Acceptance(entry,read) {
  const bound = entry.postgresC72Acceptance;
  assert.deepEqual([entry.component,entry.manifest?.path,bound?.path],['postgres',source+'reviewed-images-c72-postgres.json',proof+'acceptance.json']);
  assert.deepEqual(entry.databaseTransition,bound);
  const bytes = await read(bound.path);
  assert.equal(hash(bytes),bound.sha256);
  const accepted = JSON.parse(bytes);
  assert.deepEqual([accepted.schema,accepted.result,accepted.parentReference,accepted.parentConfigId],
    ['otziv-postgres-c72-acceptance-v1','PASS',PARENT,PARENT_ID]);
  const publication = JSON.parse(await read(entry.publication.path));
  for (const key of ['reference','commit','run','attempt']) {
    assert.equal(accepted[key],entry[key]);
    assert.equal(accepted[key],publication[key]);
  }
  assert.equal(accepted.imageConfigId,publication.imageId);
  assert.deepEqual(accepted.pair,{postgres:{reference:entry.reference,imageConfigId:publication.imageId},
    keycloak:{reference:issuer.reference,imageConfigId:issuer.config}});
  assert.equal(accepted.runtimePath,directory+'vulnerabilities.runtime-c72.json.gz');
  for (const [key,file] of Object.entries({capturePath:'capture',replayPath:'replay',captureWindowPath:'capture-window'}))
    assert.equal(accepted[key],proof+'rehearsal/'+file+'.json');
  for (const path of [entry.publication.path,accepted.runtimePath,accepted.capturePath,accepted.replayPath,accepted.captureWindowPath,
    ...['vulnerabilities.json','vulnerabilities.adjudications.json','vulnerabilities.triage.json','registry-amd64-config.json'].map(n=>directory+n)])
    assert.ok(accepted.files?.[path],path);
  assert.deepEqual(accepted.issuerSources.map(item=>item.path),issuerSources,'c72_issuer_sources');
  for (const item of accepted.issuerSources)
    assert.equal(hash(await read(item.path)),item.sha256,'c72_issuer_source_changed:'+item.path);
  for (const path of executed) assert.ok(accepted.executedSources?.[path],path);
  for (const [path,sha] of Object.entries({...accepted.files,...accepted.executedSources})) {
    assert.ok(path.startsWith(source) && !/[\\:]/.test(path) && path.split('/').every(p=>p && p!=='.' && p!=='..'));
    assert.equal(hash(await read(path)),sha,'postgres_c72_evidence_changed:'+path);
  }
  await validateC72Scan(publication,entry.publication.path,read);
  await validatePostgresRehearsal(accepted,read,transition);
  return accepted;
}

export async function validateC72Transition(entry,image,read) {
  const accepted = await validateC72Acceptance(entry,read);
  const bytes = await read(source+'c72-postgres-parent.json');
  assert.equal(hash(bytes),parentHash);
  const parent = await withPostgresReviewRenewal(() => validateC71Transition(JSON.parse(bytes),image,read));
  assert.equal(parent.postgresReference,PARENT);
  assert.equal(parent.postgresConfigId,PARENT_ID);
  return {...parent,postgresReference:entry.reference,postgresConfigId:accepted.imageConfigId,
    postgresC72Acceptance:entry.postgresC72Acceptance,ordinaryDeploymentUpgradeAuthorized:false};
}

export async function coupleC72(readiness,entry,read,validateParent) {
  assert.equal(readiness?.postgresC72Acceptance?.path,proof+'acceptance.json','c72_pair_required');
  const active=await read(source+'c72-keycloak-parent.json');
  assert.equal(hash(active),issuerParentHash,'c72_changed_issuer');
  assert.deepEqual(entry,JSON.parse(active),'c72_expected_active_issuer');
  const paired=await coupleC71(readiness,entry,read,validateParent);
  assert.equal(paired.requiredKeycloakReference,issuer.reference);
  assert.equal(paired.requiredKeycloakConfigId,issuer.config);
  return paired;
}
