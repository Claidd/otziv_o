"""Stopped-container inventory and ELF imports for C69. Reuses the unchanged C64 inspector; candidate programs are never executed."""
import argparse, gzip, hashlib, json, pathlib, subprocess, sys, tempfile

BASE = pathlib.Path(__file__).parent


def main():
    parser = argparse.ArgumentParser()
    for key in ['candidate', 'output', 'temporary-directory']: parser.add_argument('--' + key, required=True)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(dir=args.temporary_directory) as temporary:
        folder = pathlib.Path(temporary)
        inherited = folder / 'inventory.json.gz'
        subprocess.run([sys.executable, '-B', str(BASE / 'postgres-c64-inspection.py'), '--candidate', args.candidate,
                        '--output', str(inherited), '--temporary-directory', str(folder)], check=True)
        record = json.loads(gzip.decompress(inherited.read_bytes()))
        assert record['schema'] == 'otziv-postgres-c64-inspection-v1'
        assert record['inspectedBinaryExecuted'] is False and record['candidate']['containerExecuted'] is False
        record.update(schema='otziv-postgres-c69-inspection-v1', baseInspectorSha256=record['inheritedInspectorSha256'],
                      inheritedInspectorSha256=record['inspectorSha256'],
                      inspectorSha256=hashlib.sha256(pathlib.Path(__file__).read_bytes()).hexdigest())
        pathlib.Path(args.output).write_bytes(gzip.compress(json.dumps(record, separators=(',', ':')).encode(), mtime=0))


if __name__ == '__main__': main()
