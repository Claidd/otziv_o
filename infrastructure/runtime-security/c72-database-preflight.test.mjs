import test from 'node:test';
import assert from 'node:assert/strict';
import {createEvidenceReader, validateReviewedDefaults} from './reviewed-image-defaults.mjs';
import {repositoryInventory} from './upstream-images.mjs';
import {validateC72Acceptance} from './postgres-c72-activation.mjs';
import {validateDatabaseTransitionReadiness} from './mysql-c73-readiness.mjs';

const root='infrastructure/runtime-security/';
const read=await createEvidenceReader(process.cwd());
const json=async path=>JSON.parse(await read(path));
const baseline=await read(root+'reviewed-images.json');
const mysqlImage=JSON.parse(baseline).images.find(x=>x.component==='mysql');
async function candidate(component) {
  const dir=root+'proofs/c72-'+component+'/';
  const {entry}=await json(dir+'activation-draft.json');
  const binding=await json(dir+'transition.json');
  return {...entry,...binding};
}

test('C72 preflight verifies both database upgrades and the exact issuer together',async()=>{
  const activations=await json(root+'reviewed-image-activations.json');
  const inventory=await repositoryInventory();
  for(const component of ['mysql','postgres']) {
    const entry=activations.images.find(item=>item.component===component);
    const proposed=await candidate(component);
    const row=inventory.find(item=>item.image===entry.reference);
    assert.ok(row);
    row.image=proposed.reference;
    // Test the candidate pair without inheriting the active generation's acceptance.
    activations.images[activations.images.indexOf(entry)]=proposed;
  }
  const verified=await validateReviewedDefaults(inventory,baseline,activations,read,true);
  assert.ok(verified.length>0);
});

test('C72 refuses a tampered MySQL rehearsal or changed rehearsal program',async()=>{
  const entry=await candidate('mysql');
  for (const file of [entry.databaseTransition.path,root+'mysql-c72-rehearsal.py']) {
    await assert.rejects(validateDatabaseTransitionReadiness(entry,mysqlImage,async path=>
      path===file?Buffer.concat([await read(path),Buffer.from(' ')]):read(path)),/mysql_c72_/);
  }
});

test('C73 refuses a tampered MySQL rehearsal or changed rehearsal program',async()=>{
  const entry=(await json(root+'reviewed-image-activations.json')).images.find(item=>item.component==='mysql');
  for (const file of [entry.databaseTransition.path,root+'mysql-c73-rehearsal.py']) {
    await assert.rejects(validateDatabaseTransitionReadiness(entry,mysqlImage,async path=>
      path===file?Buffer.concat([await read(path),Buffer.from(' ')]):read(path)),/mysql_c73_/);
  }
});

test('C72 rejects unauthenticated changes to the PostgreSQL capture, replay and runtime',async()=>{
  const pg=await candidate('postgres');
  const acceptance=await json(pg.databaseTransition.path);
  for (const file of [acceptance.captureWindowPath,acceptance.replayPath,acceptance.runtimePath]) {
    await assert.rejects(validateC72Acceptance(pg,async path=>
      path===file?Buffer.alloc(0):read(path)),/postgres_c72_evidence_changed/);
  }
});

test('C72 refuses an issuer source which differs from the one used for the rehearsal',async()=>{
  const pg=await candidate('postgres');
  await assert.rejects(validateC72Acceptance(pg,async path=>
    path===root+'c72-keycloak-parent.json'?Buffer.alloc(0):read(path)),/issuer_source_changed/);
});
