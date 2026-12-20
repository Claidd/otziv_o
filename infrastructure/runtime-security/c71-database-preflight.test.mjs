import test from 'node:test';
import assert from 'node:assert/strict';
import {createEvidenceReader, validateReviewedDefaults} from './reviewed-image-defaults.mjs';
import {repositoryInventory} from './upstream-images.mjs';
import {validateC71Acceptance,validateC71Issuer} from './postgres-c71-activation.mjs';
import {validateDatabaseTransitionReadiness} from './mysql-c71-readiness.mjs';

const root='infrastructure/runtime-security/';
const read=await createEvidenceReader(process.cwd());
const json=async path=>JSON.parse(await read(path));
const baseline=await read(root+'reviewed-images.json');
const mysqlImage=JSON.parse(baseline).images.find(x=>x.component==='mysql');
async function candidate(component) {
  const dir=root+'proofs/c71-'+component+'/';
  const {entry}=await json(dir+'activation-draft.json');
  const binding=await json(dir+'transition.json');
  return {...entry,...binding};
}

test('C71 preflight verifies both database upgrades and the exact issuer together',async()=>{
  const activations=await json(root+'reviewed-image-activations.json');
  const inventory=await repositoryInventory();
  for(const component of ['mysql','postgres','keycloak']) {
    const entry=activations.images.find(item=>item.component===component);
    const proposed=await candidate(component);
    const row=inventory.find(item=>item.image===entry.reference);
    assert.ok(row);
    row.image=proposed.reference;
    // Test the historical pair without inheriting the active generation's acceptance.
    activations.images[activations.images.indexOf(entry)]=proposed;
  }
  const verified=await validateReviewedDefaults(inventory,baseline,activations,read,true);
  assert.ok(verified.length>0);
});

test('C71 refuses a tampered MySQL rehearsal or changed rehearsal program',async()=>{
  const entry=await candidate('mysql');
  for (const file of [entry.databaseTransition.path,root+'mysql-c71-rehearsal.py']) {
    await assert.rejects(validateDatabaseTransitionReadiness(entry,mysqlImage,async path=>
      path===file?Buffer.concat([await read(path),Buffer.from(' ')]):read(path)),/mysql_c71_/);
  }
});

test('C71 rejects unauthenticated changes to the PostgreSQL capture, replay and runtime',async()=>{
  const pg=await candidate('postgres');
  const acceptance=await json(pg.databaseTransition.path);
  for (const file of [acceptance.captureWindowPath,acceptance.replayPath,acceptance.runtimePath]) {
    await assert.rejects(validateC71Acceptance(pg,async path=>
      path===file?Buffer.alloc(0):read(path)),/postgres_c71_evidence_changed/);
  }
});

test('C71 refuses substitution of the issuer filesystem proof',async()=>{
  const kc=await candidate('keycloak');
  const publication=await json(kc.publication.path);
  await assert.rejects(validateC71Issuer(kc,publication,async path=>
    path===root+'proofs/c71-keycloak/inspection/runtime.json.gz'?Buffer.alloc(0):read(path)),assert.AssertionError);
});
