import {existsSync,unlinkSync,readdirSync,readFileSync,writeFileSync,mkdirSync,statSync,chmodSync} from 'node:fs';
import {execFileSync} from 'node:child_process';
import {createHash} from 'node:crypto';
const root='/refresh/root', info=root+'/var/lib/dpkg/info';
const expected=new Set(['libc-bin','libc6','locales']);
const version='2.41-12+deb13u6', previous='2.41-12+deb13u3';
const fields=text=>Object.fromEntries([...text.matchAll(/^([\w-]+): (.*)$/gm)].map(([,k,v])=>[k,v]));
const md5=path=>createHash('md5').update(readFileSync(path)).digest('hex');
let records=readFileSync('/refresh/status','utf8').trimEnd().split(/\n\n/);
const debs=readdirSync('/refresh/debs').filter(x=>x.endsWith('.deb'));
if(debs.length!==3)throw Error('glibc_package_count');
for(const file of debs){
  const deb='/refresh/debs/'+file, control=execFileSync('dpkg-deb',['-f',deb],{encoding:'utf8'}), data=fields(control);
  if(!expected.delete(data.Package)||data.Version!==version||data.Architecture!==(data.Package==='locales'?'all':'amd64'))
    throw Error('unexpected_glibc_package');
  const before=records.filter(x=>fields(x).Package===data.Package);
  if(before.length!==1)throw Error('glibc_parent_package_missing');
  const previousFields=fields(before[0]);
  if(previousFields.Version!==previous||previousFields.Status!=='install ok installed'||previousFields.Architecture!==data.Architecture)
    throw Error('glibc_parent_version_changed');
  execFileSync('dpkg-deb',['-x',deb,root]);
  const directory='/refresh/control-'+data.Package;mkdirSync(directory);
  execFileSync('dpkg-deb',['-e',deb,directory]);
  const stem=info+'/'+data.Package+(data['Multi-Arch']==='same'?':amd64':'');
  for(const entry of readdirSync(directory))if(entry!=='control'){
    writeFileSync(stem+'.'+entry,readFileSync(directory+'/'+entry));
    // dpkg keeps the control member mode, e.g. 0755 maintainer scripts.
    chmodSync(stem+'.'+entry,statSync(directory+'/'+entry).mode&0o7777);
  }
  const members=execFileSync('tar',['-tf','-'],{input:execFileSync('dpkg-deb',['--fsys-tarfile',deb],{maxBuffer:128*1024*1024}),encoding:'utf8'});
  writeFileSync(stem+'.list',members.trimEnd().split('\n').map(x=>x.replace(/^\.\//,'/').replace(/\/$/,'')||'/.').join('\n')+'\n');
  let replacement=control.trimEnd()+'\nStatus: install ok installed';
  // A conffile record is kept only when the parent file is unmodified and the new conffile is byte-identical.
  const conffiles=before[0].match(/^Conffiles:\n(?: .+\n?)+/m);
  const declared=(()=>{try{return readFileSync(directory+'/conffiles','utf8').split('\n').filter(Boolean).sort();}catch{return [];}})();
  const recorded=conffiles?conffiles[0].trimEnd().split('\n').slice(1).map(x=>x.trim().split(' ')):[];
  if(JSON.stringify(recorded.map(([path])=>path).sort())!==JSON.stringify(declared))throw Error('glibc_conffile_set_changed');
  for(const [path,sum] of recorded){
    // Preserve the deliberate omissions in the minimal PostgreSQL root filesystem.
    if(['/etc/bindresvport.blacklist','/etc/default/nss','/etc/gai.conf'].includes(path)){
      if(existsSync('/refresh/parent-conffiles'+path)||md5(root+path)!==sum)throw Error('glibc_omissions_changed');
      unlinkSync(root+path);
      continue;
    }
    if(md5('/refresh/parent-conffiles'+path)!==sum)throw Error('glibc_parent_conffile_modified');
    if(md5(root+path)!==sum)throw Error('glibc_conffile_changed');
  }
  if(conffiles)replacement+='\n'+conffiles[0].trimEnd();
  records=records.map(x=>fields(x).Package===data.Package?replacement:x);
}
if(expected.size)throw Error('glibc_package_set_incomplete');
writeFileSync(root+'/var/lib/dpkg/status',records.join('\n\n')+'\n');
