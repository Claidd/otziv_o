"""Capture the C66 stopped-image inventory for comparison with the accepted C48 filesystem."""
import argparse
import gzip
import hashlib
import importlib.util
import json
import pathlib
import subprocess
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--candidate', required=True)
    parser.add_argument('--output', required=True, type=pathlib.Path)
    args = parser.parse_args()
    source = ROOT / 'apt-c48-inspection.py'
    spec = importlib.util.spec_from_file_location('c48_inspection', source)
    inspector = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(inspector)
    # A cold OCI export on a shared Docker host can take longer than the small inspection commands.
    original_docker = inspector.base.docker
    def docker(*arguments):
        if arguments[0] == 'export':
            return subprocess.check_output(['docker', *arguments], stderr=subprocess.PIPE, timeout=900)
        return original_docker(*arguments)
    inspector.base.docker = docker
    with tempfile.TemporaryDirectory(prefix='otziv-c66-stopped-') as temporary:
        candidate = inspector.inspect(args.candidate, pathlib.Path(temporary), {})
    candidate.pop('captured')
    result = {'schema': 'otziv-passkey-c66-runtime-v1', 'candidate': candidate,
              'sources': {path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in
                          [pathlib.Path(__file__), source, ROOT / 'ssl-refresh-inspection.py']}}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_bytes(gzip.compress(json.dumps(result, separators=(',', ':')).encode(), mtime=0))


if __name__ == '__main__':
    main()
