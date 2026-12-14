import assert from 'node:assert/strict';
import {hash} from './postgres-c51-adjudication.mjs';
import {C71_PARENT as PARENT, C71_PARENT_CONFIG as PARENT_ID} from './postgres-c71-adjudication.mjs';
import {withPostgresReviewRenewal} from './postgres-review-renewal.mjs';
import {C51_REQUIRED_CHECKS,
  validatePostgresRehearsal} from './postgres-c51-activation.mjs';
import {validateC69Transition,coupleC69WithC66,C66_KEYCLOAK_REFERENCE,C66_KEYCLOAK_CONFIG} from './postgres-c69-activation.mjs';
import {gunzipSync} from 'node:zlib';
import {C26_POLICY,checkKeycloakRuntimeDependencies} from './keycloak-runtime-dependencies.mjs';
import {c71Receipt} from './postgres-c71-adjudication.mjs';
import {buildTriage} from './triage-report.mjs';
import {combinedScanSummary} from './scan-verdict.mjs';
import {summarizeReport, TRIVY_IMAGE} from './scan.mjs';

const source = 'infrastructure/runtime-security/';
const proof = source+'proofs/c71-postgres/';
const directory = proof+'publication/';
const parentHash = '679d944e00cf6f291f19a5cb5085f7f2db8ba965e23a3df825853abcbcf9c9cb';
const issuerParentHash = 'e3b2ca7df52e572150edfa499f72a03fdba02e2765823592eaeb4c919127d8dc';
const issuerInventoryHash = '051d910c5c4f83c877b50aa197e11bb96e17b0c45c8e20bff33e27d4feced45e';
const issuerProof = source+'proofs/c71-keycloak/';
const issuer = {reference:C66_KEYCLOAK_REFERENCE,config:C66_KEYCLOAK_CONFIG};
const candidateIssuer = {reference:'ghcr.io/claidd/otziv-security@sha256:df30b76360ce8b273f7076a7ff3f545895daf01a57be017ee4e4fdddd1182fe7',config:'sha256:be0cd957413280161a0d3550ae00a6c92490344d47718076497be35c2984d9a0'};
const transition = {generation:'c71',source:PARENT,sourceConfig:PARENT_ID,sourceVersion:'17.12',targetVersion:'17.12',
  checks:[...C51_REQUIRED_CHECKS,'server_version_unchanged','postgres_indexes_valid'],issuer,candidateIssuer};
const executed = [
  "postgres-c69-inspection.py",
  "postgres-c64-inspection.py",
  "postgres-c58-inspection.py",
  "ssl-refresh-inspection.py",
  "postgres-c71-adjudication.mjs",
  "postgres-c71-rehearsal.py",
  "postgres-c71-capture-window.py",
  "builds/c71-postgres/Dockerfile",
  "builds/c71-postgres/update-status.mjs",
  "c71-postgres-glibc-delta.json",
].map(p=>source+p);
const issuerSources = [
  "builds/c71-keycloak/Dockerfile",
  "passkeys-c66-inspection.py",
  "apt-c48-inspection.py",
  "c71-keycloak-parent.json"
].map(p=>source+p);

export async function validateC71Scan(publication,path,read) {
  assert.deepEqual([publication.component,publication.manifestSet,path],['postgres','c71-postgres',directory+'publication.json']);
  const [rawBytes,receiptBytes,triageBytes,configBytes,runtimeBytes] = await Promise.all([
    'vulnerabilities.json','vulnerabilities.adjudications.json','vulnerabilities.triage.json',
    'registry-amd64-config.json','vulnerabilities.runtime-c71.json.gz'].map(file=>read(directory+file)));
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
  const postgres = await c71Receipt(raw,rawBytes,receipt.postgres.immutableImageId,runtimeBytes,publication.commit);
  assert.deepEqual(receipt.postgres,postgres);
  const security = {...combinedScanSummary(summarizeReport(raw),{grafana:receipt,alloy:receipt.alloy,postgres}),scannerImage:TRIVY_IMAGE};
  assert.deepEqual(publication.security,security);
  assert.deepEqual([security.result,security.effectiveBlockingFixedHighOrCritical,security.unresolvedRiskReview],['PASS',0,'NONE']);
}
export async function validateC71Acceptance(entry,read) {
  const bound = entry.postgresC71Acceptance;
  assert.deepEqual([entry.component,entry.manifest?.path,bound?.path],['postgres',source+'reviewed-images-c71-postgres.json',proof+'acceptance.json']);
  assert.deepEqual(entry.databaseTransition,bound);
  const bytes = await read(bound.path);
  assert.equal(hash(bytes),bound.sha256);
  const accepted = JSON.parse(bytes);
  assert.deepEqual([accepted.schema,accepted.result,accepted.parentReference,accepted.parentConfigId],
    ['otziv-postgres-c71-acceptance-v1','PASS',PARENT,PARENT_ID]);
  const publication = JSON.parse(await read(entry.publication.path));
  for (const key of ['reference','commit','run','attempt']) {
    assert.equal(accepted[key],entry[key]);
    assert.equal(accepted[key],publication[key]);
  }
  assert.equal(accepted.imageConfigId,publication.imageId);
  assert.deepEqual(accepted.pair,{postgres:{reference:entry.reference,imageConfigId:publication.imageId},
    keycloak:{reference:candidateIssuer.reference,imageConfigId:candidateIssuer.config}});
  assert.equal(accepted.runtimePath,directory+'vulnerabilities.runtime-c71.json.gz');
  for (const [key,file] of Object.entries({capturePath:'capture',replayPath:'replay',captureWindowPath:'capture-window'}))
    assert.equal(accepted[key],proof+'rehearsal/'+file+'.json');
  for (const path of [entry.publication.path,accepted.runtimePath,accepted.capturePath,accepted.replayPath,accepted.captureWindowPath,
    ...['vulnerabilities.json','vulnerabilities.adjudications.json','vulnerabilities.triage.json','registry-amd64-config.json'].map(n=>directory+n)])
    assert.ok(accepted.files?.[path],path);
  assert.deepEqual(accepted.issuerSources.map(item=>item.path),issuerSources,'c71_issuer_sources');
  for (const item of accepted.issuerSources)
    assert.equal(hash(await read(item.path)),item.sha256,'c71_issuer_source_changed:'+item.path);
  for (const path of executed) assert.ok(accepted.executedSources?.[path],path);
  for (const [path,sha] of Object.entries({...accepted.files,...accepted.executedSources})) {
    assert.ok(path.startsWith(source) && !/[\\:]/.test(path) && path.split('/').every(p=>p && p!=='.' && p!=='..'));
    assert.equal(hash(await read(path)),sha,'postgres_c71_evidence_changed:'+path);
  }
  await validateC71Scan(publication,entry.publication.path,read);
  await validatePostgresRehearsal(accepted,read,transition);
  return accepted;
}

export async function validateC71Transition(entry,image,read) {
  const accepted = await validateC71Acceptance(entry,read);
  const bytes = await read(source+'c71-postgres-parent.json');
  assert.equal(hash(bytes),parentHash);
  const parent = await withPostgresReviewRenewal(() => validateC69Transition(JSON.parse(bytes),image,read));
  assert.equal(parent.postgresReference,PARENT);
  assert.equal(parent.postgresConfigId,PARENT_ID);
  return {...parent,postgresReference:entry.reference,postgresConfigId:accepted.imageConfigId,
    postgresC71Acceptance:entry.postgresC71Acceptance,ordinaryDeploymentUpgradeAuthorized:false};
}

async function validateIssuerRuntime(publication,read) {
  const inventory=await read(issuerProof+'inspection/runtime.json.gz');
  assert.equal(hash(inventory),issuerInventoryHash,'c71_changed_issuer_inventory');
  const unpack=bytes=>JSON.parse(gunzipSync(bytes,{maxOutputLength:8*1024*1024}));
  const {candidate,sources}=unpack(inventory);
  const {candidate:old}=unpack(await read(source+'proofs/c66-keycloak/inspection/runtime.json.gz'));
  assert.equal(candidate.containerExecuted,false);
  assert.equal(candidate.reference,publication.reference);
  assert.ok([publication.imageId,publication.reference.split('@')[1]].includes(candidate.imageId));
  for (const name of ['passkeys-c66-inspection.py','apt-c48-inspection.py','ssl-refresh-inspection.py'])
    assert.equal(sources[name],hash(await read(source+name)));
  const config=await read(issuerProof+'publication/registry-amd64-config.json');
  assert.equal('sha256:'+hash(config),publication.imageId);
  assert.deepEqual(candidate.rootfs,JSON.parse(config).rootfs.diff_ids);
  assert.deepEqual(candidate.rootfs.slice(0,-2),old.rootfs);
  const revision='com.otziv.publication.revision';
  assert.deepEqual(candidate.configuration,{...old.configuration,Labels:{...old.configuration.Labels,[revision]:publication.commit}});
  const app=files=>Object.fromEntries(Object.entries(files).filter(([name])=>name.startsWith('opt/')));
  assert.ok(Object.keys(app(old.inventory)).length>0);
  assert.deepEqual(app(candidate.inventory),app(old.inventory),'c71_issuer_application_changed');
  const raw=await read(issuerProof+'publication/vulnerabilities.json');
  const previous=await read(source+'proofs/c66-keycloak/publication/vulnerabilities.json');
  const packages=bytes=>JSON.parse(bytes).Results.filter(row=>row.Class==='os-pkgs').flatMap(row=>row.Packages);
  const changed=['libc-bin','libc6','locales'];
  const other=bytes=>packages(bytes).filter(pkg=>!changed.includes(pkg.Name)).map(pkg=>[pkg.Name,pkg.Epoch,pkg.Version,pkg.Release,pkg.Arch]).sort();
  assert.ok(other(previous).length>10);
  assert.deepEqual(other(raw),other(previous),'c71_issuer_unrelated_package_changed');
  for (const name of changed) {
    const version=bytes=>packages(bytes).filter(pkg=>pkg.Name===name).map(pkg=>[pkg.Version,pkg.Release,pkg.Arch]);
    const arch=name==='locales'?'all':'amd64';
    assert.deepEqual(version(previous),[['2.35','0ubuntu3.14',arch]]);
    assert.deepEqual(version(raw),[['2.35','0ubuntu3.19',arch]]);
  }
  const receipt=checkKeycloakRuntimeDependencies(raw,publication.imageId,C26_POLICY);
  assert.equal(receipt.result,'PASS');
  assert.deepEqual(receipt,JSON.parse(await read(issuerProof+'publication/known-runtime-dependencies.json')));
}

export async function validateC71Issuer(entry,publication,read) {
  const binding=entry.migrationAcceptance;
  assert.deepEqual(binding,entry.passkeyRefreshAcceptance);
  assert.equal(binding.path,issuerProof+'acceptance.json');
  const bytes=await read(binding.path);
  assert.equal(hash(bytes),binding.sha256);
  const value=JSON.parse(bytes);
  assert.deepEqual([value.schema,value.result,value.parentReference,value.parentConfigId],
    ['otziv-passkey-c71-acceptance-v1','PASS',issuer.reference,issuer.config]);
  for (const k of ['reference','commit','run','attempt']) assert.equal(value[k],publication[k]);
  assert.equal(value.imageConfigId,publication.imageId);
  assert.deepEqual([publication.reference,publication.imageId],[candidateIssuer.reference,candidateIssuer.config]);
  for (const name of ['inspection/runtime.json.gz','publication/publication.json','publication/registry-amd64-config.json',
    'publication/known-runtime-dependencies.json']) assert.equal(hash(await read(issuerProof+name)),value.files[name]);
  await validateIssuerRuntime(publication,read);
  return value;
}

export async function coupleC71(readiness,entry,read,validateParent) {
  assert.equal(readiness?.postgresC71Acceptance?.path,proof+'acceptance.json','c71_pair_required');
  assert.equal(entry?.manifest?.path,source+'reviewed-images-c71-keycloak.json','c71_issuer_required');
  const parent=await read(source+'c71-keycloak-parent.json');
  assert.equal(hash(parent),issuerParentHash);
  await coupleC69WithC66(readiness,JSON.parse(parent),read,validateParent);
  const accepted=await validateC71Issuer(entry,JSON.parse(await read(entry.publication.path)),read);
  assert.deepEqual(accepted.postgresAcceptance,readiness.postgresC71Acceptance);
  return {...readiness,requiredKeycloakReference:candidateIssuer.reference,requiredKeycloakConfigId:candidateIssuer.config,
    acceptancePath:entry.migrationAcceptance.path,proofSha256:entry.migrationAcceptance.sha256};
}
