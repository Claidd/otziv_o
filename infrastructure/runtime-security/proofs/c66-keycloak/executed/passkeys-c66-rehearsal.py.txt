"""Rehearse C48 -> C66 -> C48 on disposable C64 volumes using the accepted C64 private dump."""
import argparse
import hashlib
import importlib.util
import json
import pathlib
import re
import subprocess
import uuid


ROOT = pathlib.Path(__file__).resolve().parents[2]
SECURITY = ROOT / 'infrastructure/runtime-security'
PROVIDER = ROOT / 'infrastructure/keycloak/security-generation'
HELPERS = PROVIDER / 'c14-migration-fix/private-runtime.py'
CAPTURE = SECURITY / 'proofs/c64-postgres/rehearsal/capture.json'
PARENT = 'ghcr.io/claidd/otziv-security@sha256:2e935efdb594ee4a3f0bc8343b1e6a76def33d70a4981cbd730ce5942ff47009'
POSTGRES = 'ghcr.io/claidd/otziv-security@sha256:424d740556e05b53387471e87ce10c8e11399bef1b2f97aad294dd9c955a9052'
NODE = 'node:22-bookworm-slim@sha256:83f487e0a63425e5b4d146fb5e5be574bcbe1b7b843d3ebafdd95eaf7767a7e5'
SCRIPTS = [PROVIDER / name for name in ('configure-passkeys.mjs', 'provision-passkeys.mjs', 'provision.mjs')]
HASH = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--private-directory', required=True, type=pathlib.Path)
    parser.add_argument('--candidate', required=True)
    parser.add_argument('--output', required=True, type=pathlib.Path)
    parser.add_argument('--local-preflight', action='store_true', help='Use an immutable local ID; ineligible for activation.')
    args = parser.parse_args()
    pattern = r'sha256:[a-f0-9]{64}' if args.local_preflight else r'ghcr\.io/claidd/otziv-security@sha256:[a-f0-9]{64}'
    if not re.fullmatch(pattern, args.candidate):
        raise SystemExit('published_candidate_required')
    source = args.private_directory.resolve()
    if source == ROOT or ROOT in source.parents:
        raise SystemExit('private_directory_must_be_outside_repository')
    spec = importlib.util.spec_from_file_location('disposable_issuer_replay', HELPERS)
    rt = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(rt)
    rt.acl(source)
    for name in ['before.json', 'after.json', 'database.dump', 'postgres.env', 'keycloak.env']:
        rt.acl(source / name)
    rt.OWNER = 'otziv-passkey-c66-' + uuid.uuid4().hex[:12]
    rt.LABEL = 'com.otziv.passkey-c66.owner'
    rt.PRIVATE = source / rt.OWNER
    rt.PRIVATE.mkdir()
    rt.acl(rt.PRIVATE)
    rt.NEW_KC = args.candidate
    rt.containers = []
    rt.stage = 'replay'
    rt.network = rt.OWNER + '-net'
    volumes = []
    network_created = False
    label = rt.LABEL + '=' + rt.OWNER
    dump = source / 'database.dump'
    capture = json.loads(CAPTURE.read_bytes())
    config_dir = rt.PRIVATE / 'configuration'
    config_dir.mkdir()
    executed_sources = {path.relative_to(ROOT).as_posix(): HASH(path) for path in [pathlib.Path(__file__), HELPERS]}
    for script in SCRIPTS:
        content = script.read_bytes()
        (config_dir / script.name).write_bytes(content)
        executed_sources[script.relative_to(ROOT).as_posix()] = hashlib.sha256(content).hexdigest()
    report = rt.REPORT = {
        'schema': 'otziv-passkey-c66-replay-v1', 'result': 'FAIL', 'checks': [],
        'mode': 'LOCAL_PREFLIGHT' if args.local_preflight else 'PUBLISHED_DIGEST',
        'productionAccess': False, 'privateRowsPublished': False, 'publishedPorts': 0,
        'captureSha256': HASH(CAPTURE), 'dumpSha256': HASH(dump), 'candidate': args.candidate,
        'parent': PARENT, 'postgres': POSTGRES,
        'sources': executed_sources
    }
    # Starting the node process in a resource-limited container can itself take several seconds.
    def request(runner, url, options=None):
        bridge = """let input=''; for await (const chunk of process.stdin) input+=chunk;
const {url,options,timeout}=JSON.parse(input);
const response=await fetch(url,{...options,redirect:'manual',signal:AbortSignal.timeout(timeout)});
console.log(JSON.stringify({status:response.status,text:await response.text()}));"""
        timeout = 45 if options else 8
        data = json.dumps({'url': url, 'options': options or {}, 'timeout': timeout * 1000}).encode()
        try:
            response = rt.docker(['exec', '-i', runner, 'node', '--input-type=module', '-e', bridge],
                                 input=data, allow=True, timeout=timeout + 30)
        except subprocess.TimeoutExpired:
            return None
        return json.loads(response.stdout) if response.returncode == 0 else None
    rt.request = request
    def volume(suffix):
        name = rt.OWNER + '-' + suffix
        rt.docker(['volume', 'create', '--label', label, name])
        volumes.append(name)
        return name

    def configure(issuer, admin, enabled):
        data = (admin['username'] + '\n' + admin['password'] + '\n').encode()
        # Share only the disposable issuer's loopback namespace; never publish a port.
        rt.docker(['run', '--rm', '-i', '--label', label, '--network', 'container:' + issuer,
                   '--read-only', '--cap-drop', 'ALL', '--security-opt', 'no-new-privileges:true',
                   '--mount', 'type=bind,source=' + str(config_dir) + ',target=/config,readonly',
                   '--memory', '256m', '--pids-limit', '80', '--entrypoint', 'node', NODE,
                   '/config/configure-passkeys.mjs', 'http://127.0.0.1:8080', 'otziv', 'otziv-mobile', enabled],
                  input=data, timeout=300)
        rt.check('realm_configuration_' + enabled, True)

    try:
        rt.check('accepted_private_dump', capture['result'] == 'PASS' and report['dumpSha256'] == capture['dumpSha256'])
        before = json.loads((source / 'before.json').read_bytes())
        after = json.loads((source / 'after.json').read_bytes())
        critical = capture['sourceBefore']['critical']
        rt.check('accepted_critical_fingerprints', before['critical'] == after['critical'] == critical == capture['sourceAfter']['critical'])
        endpoint = rt.docker(['context', 'inspect', '--format', '{{.Endpoints.docker.Host}}']).stdout.decode().strip()
        rt.check('local_docker_only', endpoint.startswith(('npipe://', 'unix://')))
        report['imageIds'] = {name: rt.inspect(image, 'image')['Id'] for name, image in
                              [('postgres', POSTGRES), ('parent', PARENT), ('candidate', args.candidate)]}
        rt.docker(['network', 'create', '--internal', '--label', label, rt.network])
        network_created = True
        rt.check('internal_network', rt.inspect(rt.network, 'network')['Internal'])
        runner = rt.OWNER + '-http'
        rt.docker(['run', '-d', '--name', runner, '--label', label, '--network', rt.network,
                   '--read-only', '--cap-drop', 'ALL', '--security-opt', 'no-new-privileges:true',
                   '--memory', '256m', '--pids-limit', '80', '--entrypoint', 'node', NODE,
                   '-e', 'setInterval(()=>{},100000)'])
        rt.containers.append(runner)
        pg_env, kc_env = source / 'postgres.env', source / 'keycloak.env'
        pg = rt.start_pg('database', POSTGRES, volume('data'), pg_env)
        rt.restore(pg, dump)
        original = rt.local_tables(pg)
        stable = [row for row in before['tables'] if row in after['tables']]
        rt.check('accepted_stable_tables_restored', len(stable) == capture['stableTableCount'] == len(original)
                 and all(row in original for row in stable))
        rt.check('restored_critical_records_exact', rt.local_critical(pg) == critical)
        report['tableCount'] = len(original)
        admin = before['admin']
        parent = rt.start_kc('source-kc', PARENT, kc_env, runner, admin)
        rt.check('source_login', report['keycloakChecks']['source-kc']['adminRead'])
        rt.stop(parent)
        schema = "SELECT jsonb_agg(to_jsonb(t) ORDER BY table_name,ordinal_position) FROM information_schema.columns t WHERE table_schema='public'"
        rt.local_sql(pg, "CREATE TABLE otziv_c66_replay(id int PRIMARY KEY, value text)")
        schema_before = rt.local_sql(pg, schema)
        candidate = rt.start_kc('candidate-kc', args.candidate, kc_env, runner, admin)
        rt.check('candidate_login', report['keycloakChecks']['candidate-kc']['adminRead'])
        rt.check('candidate_preserves_credentials_roles', rt.local_critical(pg) == critical)
        denied = rt.request(runner, 'http://' + candidate + ':8080/realms/master/otziv-security/generation/00000000-0000-0000-0000-000000000000')
        rt.check('unauthenticated_provider_denied', denied and denied['status'] == 401)
        configure(candidate, admin, 'true')
        rt.local_sql(pg, "INSERT INTO otziv_c66_replay VALUES (1,'Иркутск—東京')")
        configure(candidate, admin, 'false')
        rt.stop(candidate)
        rt.check('issuer_did_not_migrate_schema', rt.local_sql(pg, schema) == schema_before)
        rt.check('configuration_preserves_credentials_roles', rt.local_critical(pg) == critical)
        latest = rt.local_tables(pg)
        backup = rt.PRIVATE / 'post-change.dump'
        with backup.open('xb') as output:
            subprocess.run(['docker', 'exec', pg, 'sh', '-c',
                            'exec pg_dump --format=custom -U "$POSTGRES_USER" -d "$POSTGRES_DB"'],
                           stdout=output, stderr=subprocess.PIPE, timeout=180, check=True)
        rt.stop(pg)
        for suffix, data_volume in [('same-volume', volumes[0]), ('fresh-restore', volume('restore'))]:
            restored = rt.start_pg(suffix + '-pg', POSTGRES, data_volume, pg_env)
            if suffix == 'fresh-restore':
                rt.restore(restored, backup)
            rt.check(suffix + '_all_tables_exact', rt.local_tables(restored) == latest)
            rollback = rt.start_kc(suffix + '-kc', PARENT, kc_env, runner, admin)
            rt.check(suffix + '_login', report['keycloakChecks'][suffix + '-kc']['adminRead'])
            rt.check(suffix + '_credentials_roles_exact', rt.local_critical(restored) == critical)
            rt.stop(rollback)
            rt.stop(restored)
        rt.check('no_host_ports', all(not rt.inspect(name)['HostConfig'].get('PortBindings') for name in rt.containers))
        report['result'] = 'PASS'
    except Exception as error:
        # Docker failures can contain private response bytes; retain them only inside the private ACL.
        (rt.PRIVATE / 'exception.txt').write_text(repr(error), encoding='utf8')
    finally:
        for kind, names, remove in [('container', rt.containers, ['rm', '-f', '-v']),
                                    ('volume', volumes, ['volume', 'rm']),
                                    ('network', [rt.network] if network_created else [], ['network', 'rm'])]:
            for name in reversed(names):
                try:
                    obj = rt.inspect(name, kind)
                    labels = obj['Config']['Labels'] if kind == 'container' else obj['Labels']
                    if labels.get(rt.LABEL) != rt.OWNER:
                        raise RuntimeError('ownership_changed')
                    rt.docker([*remove, name])
                except Exception:
                    report['result'] = 'FAIL'
        report['ownedResourcesRemaining'] = {
            kind: len(rt.docker([kind, 'ls', '-aq' if kind == 'container' else '-q', '--filter', 'label=' + label]).stdout.split())
            for kind in ('container', 'volume', 'network')}
        if any(report['ownedResourcesRemaining'].values()):
            report['result'] = 'FAIL'
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_bytes((json.dumps(report, indent=2) + '\n').encode())
    print(report['result'])
    return 0 if report['result'] == 'PASS' else 1


if __name__ == '__main__':
    raise SystemExit(main())
