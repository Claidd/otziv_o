import assert from 'node:assert/strict';
import {hash} from './postgres-c51-adjudication.mjs';
import {c64Receipt, C64_PARENT as PARENT, C64_PARENT_CONFIG as PARENT_ID} from './postgres-c64-quic-extension.mjs';
import {C48_KEYCLOAK_REFERENCE, C48_KEYCLOAK_CONFIG, C51_REQUIRED_CHECKS,
  validatePostgresRehearsal} from './postgres-c51-activation.mjs';
import {validateC58Transition} from './postgres-c58-activation.mjs';
import {buildTriage} from './triage-report.mjs';
import {combinedScanSummary} from './scan-verdict.mjs';
import {summarizeReport, TRIVY_IMAGE} from './scan.mjs';

const source = 'infrastructure/runtime-security/';
const proof = source+'proofs/c64-postgres/';
const directory = proof+'publication/';
const parentHash = '26d43ead03e523f231b3e45142ced3e5cf41484188d93a45fa83e784a00630f4';
const transition = {generation:'c64',source:PARENT,sourceConfig:PARENT_ID,sourceVersion:'17.12',targetVersion:'17.12',
  checks:[...C51_REQUIRED_CHECKS,'server_version_unchanged','postgres_indexes_valid']};

export async function validateC64Scan(publication,path,read) {
  assert.deepEqual([publication.component,publication.manifestSet,path],['postgres','c64-postgres',directory+'publication.json']);
  const [rawBytes,receiptBytes,triageBytes,configBytes,runtimeBytes] = await Promise.all([
    'vulnerabilities.json','vulnerabilities.adjudications.json','vulnerabilities.triage.json',
    'registry-amd64-config.json','vulnerabilities.runtime-c64.json.gz'].map(file=>read(directory+file)));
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
  const postgres = await c64Receipt(raw,rawBytes,receipt.postgres.immutableImageId,runtimeBytes,publication.commit);
  assert.deepEqual(receipt.postgres,postgres);
  const security = {...combinedScanSummary(summarizeReport(raw),{grafana:receipt,alloy:receipt.alloy,postgres}),scannerImage:TRIVY_IMAGE};
  assert.deepEqual(publication.security,security);
  assert.deepEqual([security.result,security.effectiveBlockingFixedHighOrCritical,security.unresolvedRiskReview],['PASS',0,'NONE']);
}

export async function validateC64Acceptance(entry,read) {
  const bound = entry.postgresC64Acceptance;
  assert.deepEqual([entry.component,entry.manifest?.path,bound?.path],['postgres',source+'reviewed-images-c64-postgres.json',proof+'acceptance.json']);
  assert.deepEqual(entry.databaseTransition,bound);
  const bytes = await read(bound.path);
  assert.equal(hash(bytes),bound.sha256);
  const accepted = JSON.parse(bytes);
  assert.deepEqual([accepted.schema,accepted.result,accepted.parentReference,accepted.parentConfigId],
    ['otziv-postgres-c64-acceptance-v1','PASS',PARENT,PARENT_ID]);
  const publication = JSON.parse(await read(entry.publication.path));
  for (const key of ['reference','commit','run','attempt']) {
    assert.equal(accepted[key],entry[key]);
    assert.equal(accepted[key],publication[key]);
  }
  assert.equal(accepted.imageConfigId,publication.imageId);
  assert.deepEqual(accepted.pair,{postgres:{reference:entry.reference,imageConfigId:publication.imageId},
    keycloak:{reference:C48_KEYCLOAK_REFERENCE,imageConfigId:C48_KEYCLOAK_CONFIG}});
  assert.equal(accepted.runtimePath,directory+'vulnerabilities.runtime-c64.json.gz');
  for (const [key,file] of Object.entries({capturePath:'capture',replayPath:'replay',captureWindowPath:'capture-window'}))
    assert.equal(accepted[key],proof+'rehearsal/'+file+'.json');
  for (const path of [entry.publication.path,accepted.runtimePath,accepted.capturePath,accepted.replayPath,accepted.captureWindowPath,
    ...['vulnerabilities.json','vulnerabilities.adjudications.json','vulnerabilities.triage.json','registry-amd64-config.json'].map(n=>directory+n)])
    assert.ok(accepted.files?.[path],path);
  const executed = ['postgres-c64-inspection.py','postgres-c58-inspection.py','ssl-refresh-inspection.py','postgres-c64-adjudication.mjs','postgres-c64-rehearsal.py',
    'postgres-c64-capture-window.py','builds/c64-postgres/Dockerfile','builds/c64-postgres/update-status.mjs','c64-postgres-os-packages.json'].map(p=>source+p);
  for (const path of executed) assert.ok(accepted.executedSources?.[path],path);
  for (const [path,sha] of Object.entries({...accepted.files,...accepted.executedSources})) {
    assert.ok(path.startsWith(source) && !/[\\:]/.test(path) && path.split('/').every(p=>p && p!=='.' && p!=='..'));
    assert.equal(hash(await read(path)),sha,'postgres_c64_evidence_changed:'+path);
  }
  await validateC64Scan(publication,entry.publication.path,read);
  await validatePostgresRehearsal(accepted,read,transition);
  return accepted;
}

export async function validateC64Transition(entry,image,read) {
  const accepted = await validateC64Acceptance(entry,read);
  const bytes = await read(source+'c64-postgres-parent.json');
  assert.equal(hash(bytes),parentHash);
  const parent = await validateC58Transition(JSON.parse(bytes),image,read);
  assert.equal(parent.postgresReference,PARENT);
  assert.equal(parent.postgresConfigId,PARENT_ID);
  // The very same C48 issuer is exercised by both transitions.
  return {...parent,postgresReference:entry.reference,postgresConfigId:accepted.imageConfigId,
    postgresC64Acceptance:entry.postgresC64Acceptance,ordinaryDeploymentUpgradeAuthorized:false};
}
