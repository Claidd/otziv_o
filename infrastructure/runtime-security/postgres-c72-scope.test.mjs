import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {gunzipSync} from 'node:zlib';
import {bindScope,additionalFindings,currentSummary,verifyScope} from './postgres-c72-scope.mjs';

import {hash} from './postgres-c51-adjudication.mjs';
const read=name=>readFileSync(new URL('./proofs/c72-postgres/publication/vulnerabilities.'+name,import.meta.url));
const receipt=JSON.parse(read('adjudications.json')).postgres;
const runtime=JSON.parse(gunzipSync(read('runtime-c72.json.gz')));
const config=receipt.imageConfigId;
const glibc={VulnerabilityID:'CVE-2026-146838',PkgName:'libc6',InstalledVersion:'2.41-12+deb13u6',
  Status:'affected',DataSource:{ID:'debian'},Severity:'HIGH'};
const findings=[glibc,...['CVE-2026-144713','CVE-2026-144715'].map(VulnerabilityID=>
  ({...glibc,VulnerabilityID,PkgName:'libkrb5-3',InstalledVersion:'1.22.3+otziv1'}))];
const decide=(f,section={})=>additionalFindings({Results:[{Type:'debian',Class:'os-pkgs',Vulnerabilities:[f],...section}]});

test('C72 evidence excludes Kerberos rules, KDC, and compiled CP1255/1258 locales',()=>{
  verifyScope(runtime,config);
  assert.throws(()=>verifyScope(runtime,'sha256:'+'0'.repeat(64)));
  for(const change of [
    c=>c.inventory['etc/krb5.conf']={kind:'file'},c=>c.inventory['usr/sbin/kadmind']={kind:'file'},
    c=>c.inventory['usr/lib/locale/locale-archive'].sha256='unknown',
    c=>c.inventory['usr/lib/locale/yi_US/LC_CTYPE']={kind:'file'},
    c=>c.configuration.Env.push('KRB5_CONFIG=/mnt/custom'),
    c=>c.configuration.Env.push('LOCPATH=/tmp/other')
  ]) {
    const copy=structuredClone(runtime);
    change(copy.candidate);
    assert.throws(()=>verifyScope(copy,config));
  }
  const changed=structuredClone(runtime);
  changed.elfImports['usr/local/pgsql/bin/postgres'].undefinedDynamicSymbols.push('krb5_aname_to_localname');
  assert.throws(()=>verifyScope(changed,config));
});

test('New fixes, different advisories, status, package, version, source and severity remain unreviewed',()=>{
  for(const f of findings) {
    assert.equal(decide(f).length,1);
    for(const change of [{FixedVersion:'next'},{InstalledVersion:'other'},{Status:'fixed'},{PkgName:'krb5-kdc'},
      {DataSource:{ID:'other'}},{Severity:'CRITICAL'},{VulnerabilityID:'CVE-2026-0000'}])
      assert.deepEqual(decide({...f,...change}),[]);
    assert.deepEqual(decide(f,{Class:'lang-pkgs'}),[]);
  }
  assert.throws(()=>currentSummary({},{...receipt,scope:{}}));
});

test('Replayed C72 evidence keeps raw totals and still blocks extra findings, tampering and duplicates',()=>{
  const proof=read('runtime-c72.json.gz');
  const bytes=Buffer.from(JSON.stringify({Metadata:{ImageID:config},Results:[
    {Type:'debian',Class:'os-pkgs',Vulnerabilities:findings}
  ]}));
  const input={...receipt,rawReportSha256:hash(bytes)};
  const reviewed=bindScope(bytes,input,proof);
  assert.throws(()=>bindScope(bytes,receipt,proof));
  assert.throws(()=>bindScope(bytes,input,Buffer.alloc(0)));
  const total=receipt.decisions.length+findings.length;
  const summary={blockingFixedHighOrCritical:0,unfixedHighOrCritical:total};
  assert.equal(currentSummary(summary,reviewed).result,'PASS');
  assert.equal(currentSummary(summary,reviewed).unfixedHighOrCritical,total);
  assert.equal(currentSummary({...summary,blockingFixedHighOrCritical:1},reviewed).result,'FAIL');
  assert.equal(currentSummary({...summary,unfixedHighOrCritical:total+1},reviewed).result,'FAIL');
  reviewed.decisions.push(reviewed.decisions.at(-1));
  assert.throws(()=>currentSummary(summary,reviewed),/duplicate scoped review/);
});
