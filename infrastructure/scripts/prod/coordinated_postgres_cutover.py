"""Select an exact reviewed PostgreSQL transition; its own backup/lock gates remain mandatory."""
import argparse
import importlib
import json
from pathlib import Path
import sys

TRANSITIONS = {
    "ghcr.io/claidd/otziv-security@sha256:7389cb21c2e0ebd6b92850c1897401962838904641bd6f16ccf1bd565820a1c7": "coordinated_postgres_gosu_1275_refresh",
    "ghcr.io/claidd/otziv-security@sha256:c1529c5114b4cee03950f92b764b1be7d938eac4cc3db23b6ac9cee08eda42fb": "coordinated_postgres_glibc_refresh",
    "ghcr.io/claidd/otziv-security@sha256:3a51c7d58720b58dd13c5c6a456d4a48eceb2141a823aaddf3f5f1cff9e7a002": "coordinated_postgres_openssl_refresh",
    "ghcr.io/claidd/otziv-security@sha256:424d740556e05b53387471e87ce10c8e11399bef1b2f97aad294dd9c955a9052": "coordinated_postgres_zstd_refresh",
    "ghcr.io/claidd/otziv-security@sha256:32adf590dacac8d07c6dcd5bfbad27d527ae2ddf18e9822a404ba52ce69524a2": "coordinated_postgres_zlib_refresh",
    "ghcr.io/claidd/otziv-security@sha256:b3eb812fca1c3e2d09a033f0059a5b8b66bf3d6567c5ad09d12c4e4d7bd4a21c": "coordinated_postgres_gosu_refresh",
}

def selected_transition(root):
    path = Path(root).resolve(strict=True) / "infrastructure/runtime-security/reviewed-image-activations.json"
    if path.is_symlink():
        raise ValueError("postgres_cutover_activation_symlink")
    entries = [item for item in json.loads(path.read_bytes()).get("images", []) if item.get("component") == "postgres"]
    if len(entries) != 1 or entries[0].get("reference") not in TRANSITIONS:
        raise ValueError("postgres_cutover_target_not_reviewed")
    return TRANSITIONS[entries[0]["reference"]]

def main():
    parser = argparse.ArgumentParser(add_help=False)
    parser.add_argument("--root", required=True)
    args, _ = parser.parse_known_args()
    importlib.import_module(selected_transition(args.root)).main()

if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print("Reviewed PostgreSQL cutover failed: " + str(error), file=sys.stderr)
        raise SystemExit(1)
