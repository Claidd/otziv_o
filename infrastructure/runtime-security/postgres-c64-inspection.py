"""Stopped-container inventory and ELF imports. Candidate programs are never executed."""
import argparse, gzip, hashlib, json, pathlib, struct, subprocess, sys, tempfile, uuid

BASE = pathlib.Path(__file__).parent
BINARIES = ['usr/local/pgsql/bin/postgres', 'usr/local/pgsql/lib/libpq.so.5.17']


def imports(data):
    assert data[:6] == b'\x7fELF\x02\x01' and struct.unpack_from('<H', data, 18)[0] == 62
    offset = struct.unpack_from('<Q', data, 40)[0]
    size, count = struct.unpack_from('<HH', data, 58)
    assert size == 64 and offset + size * count <= len(data)
    sections = [struct.unpack_from('<IIQQQQIIQQ', data, offset + size * i) for i in range(count)]
    names = set()
    for section in sections:
        if section[1] != 11: continue
        assert section[9] == 24 and section[5] % 24 == 0
        strings = sections[section[6]]
        table = data[strings[4]:strings[4] + strings[5]]
        for at in range(section[4], section[4] + section[5], 24):
            name, _, _, defined, _, _ = struct.unpack_from('<IBBHQQ', data, at)
            if name and defined == 0:
                assert name < len(table)
                end = table.index(0, name)
                names.add(table[name:end].decode('ascii'))
    assert names
    return sorted(names)


def main():
    parser = argparse.ArgumentParser()
    for key in ['candidate','output','temporary-directory']: parser.add_argument('--' + key, required=True)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(dir=args.temporary_directory) as temporary:
        folder = pathlib.Path(temporary)
        inherited = folder / 'inventory.json.gz'
        subprocess.run([sys.executable, '-B', str(BASE / 'postgres-c58-inspection.py'), '--candidate', args.candidate,
                        '--output', str(inherited), '--temporary-directory', str(folder)], check=True)
        record = json.loads(gzip.decompress(inherited.read_bytes()))
        assert record['schema'] == 'otziv-postgres-c58-inspection-v1'
        container = subprocess.check_output(['docker','create','--network','none','--name','otziv-c64-inspect-' + uuid.uuid4().hex,
                                            '--entrypoint','/not-executed',args.candidate], text=True).strip()
        try:
            symbols = {}
            for index, path in enumerate(BINARIES):
                target = folder / str(index)
                subprocess.run(['docker','cp',container + ':/' + path,str(target)], check=True)
                data = target.read_bytes()
                digest = hashlib.sha256(data).hexdigest()
                assert record['candidate']['inventory'][path]['sha256'] == digest
                symbols[path] = {'sha256':digest,'undefinedDynamicSymbols':imports(data)}
        finally:
            subprocess.run(['docker','rm','-v',container],check=True,stdout=subprocess.DEVNULL)
        record.update(schema='otziv-postgres-c64-inspection-v1', elfImports=symbols,
                      inheritedInspectorSha256=record['inspectorSha256'],
                      inspectorSha256=hashlib.sha256(pathlib.Path(__file__).read_bytes()).hexdigest())
        pathlib.Path(args.output).write_bytes(gzip.compress(json.dumps(record,separators=(',',':')).encode(),mtime=0))


if __name__ == '__main__': main()
