import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {gunzipSync} from 'node:zlib';
import {checkClientOnly,reviewC72Findings,effectiveC72Summary} from './postgres-c72-adjudication.mjs';

const image = () => JSON.parse(gunzipSync(readFileSync(new URL(
  'proofs/c71-postgres/publication/vulnerabilities.runtime-c71.json.gz',import.meta.url)))).candidate;
const finding = {PkgName:'libkrb5-3', InstalledVersion:'1.22.3+otziv1', VulnerabilityID:'CVE-2026-137717',
  Severity:'HIGH',DataSource:{ID:'debian'}};
const review = (f,section={}) => reviewC72Findings({Results:[
  {Class:'os-pkgs',Type:'debian',Vulnerabilities:[{...finding,...f}],...section}]});

test('KDC review requires a client-only database runtime and the exact inventoried shared objects',()=>{
  const client=image();
  checkClientOnly(client);
  client.inventory['usr/sbin/krb5kdc']={kind:'file'};
  assert.throws(()=>checkClientOnly(client),/kdc_present/);
  delete client.inventory['usr/sbin/krb5kdc'];
  delete client.inventory['usr/lib/x86_64-linux-gnu/libkrb5.so.3.3'];
  assert.throws(()=>checkClientOnly(client),/client_missing/);
});
test('KDC review never transfers to fixes, another package, version, source, severity, or advisory',()=>{
  assert.equal(review({}).length,1);
  for(const f of [{FixedVersion:'1.22.4'},{PkgName:'krb5-kdc'},{InstalledVersion:'1.22.3-1'},
    {VulnerabilityID:'CVE-2026-0000'},{Severity:'CRITICAL'},{DataSource:{ID:'other'}}])
    assert.deepEqual(review(f),[]);
  assert.deepEqual(review({},{Class:'lang-pkgs'}),[]);
  assert.equal(effectiveC72Summary({}, {status:'REJECTED'}).result,'FAIL');
});
