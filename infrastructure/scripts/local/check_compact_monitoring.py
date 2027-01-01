"""Compare local Compose builds or published monitoring images to their pinned inputs, without starting them."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tarfile


ROOT = Path(__file__).resolve().parents[3]
PROJECT = "otziv-prod-local"
PLATFORM = "linux/amd64"
# Local previews with a published compact counterpart have their own manifest.
PUBLISHED = {"grafana": "c76", "alloy": "c77", "prometheus": "c78", "loki": "c78", "tempo": "c78"}
LAYER_LIMITS = {"grafana": 4, "alloy": 3, "prometheus": 4, "loki": 3, "tempo": 3}


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True).strip()


def check_local_engine():
    endpoint = docker("context", "inspect", "--format", "{{.Endpoints.docker.Host}}")
    if not os.environ.get("DOCKER_CONTEXT"):
        endpoint = os.environ.get("DOCKER_HOST") or endpoint
    if not endpoint.startswith(("unix://", "npipe://")):
        raise RuntimeError("Select a local Docker socket for this check")


def fingerprint(archive):
    component_list = "usr/share/otziv-build/alloy.packages.txt"
    components = set()
    """Stream hashes and filesystem metadata. Never extract the rootfs onto the host."""
    result = {}
    for member in archive:
        digest = None
        if member.isfile():
            with archive.extractfile(member) as stream:
                hasher = hashlib.sha256()
                if member.name == component_list:
                    for line in stream:
                        hasher.update(line)
                        if line.startswith(b"github.com/grafana/alloy/internal/component/"):
                            components.add(line.strip().decode())
                for block in iter(lambda: stream.read(1024 * 1024), b""):
                    hasher.update(block)
                digest = hasher.hexdigest()
        attrs = {k: v for k, v in member.pax_headers.items() if ".xattr." in k}
        result[member.name] = (member.type, member.mode, member.uid, member.gid,
                               member.linkname, attrs, digest)
    return result, components


def filesystem(ref, component):
    # Never run the entrypoint, attach the Docker socket or mount project data.
    cid = docker("create", "--pull=never", "--platform", PLATFORM, "--network", "none",
                 "--label", f"com.docker.compose.project={PROJECT}",
                 "--label", "com.docker.compose.oneoff=True",
                 "--label", f"com.docker.compose.service=verify-{component}", ref)
    try:
        with subprocess.Popen(["docker", "export", cid], stdout=subprocess.PIPE) as proc:
            with tarfile.open(fileobj=proc.stdout, mode="r|") as archive:
                result = fingerprint(archive)
            if proc.wait() != 0 or not result[0]:
                raise RuntimeError(f"Could not export {component}")
        return result
    finally:
        docker("rm", "-v", cid)


def inspect(ref):
    image, = json.loads(docker("image", "inspect", "--platform", PLATFORM, ref))
    config = image["Config"]
    runtime = {k: config.get(k) for k in (
        "Entrypoint", "Cmd", "User", "ExposedPorts", "Healthcheck", "StopSignal", "Volumes",
    )}
    runtime["WorkingDir"] = config.get("WorkingDir") or "/"
    runtime["Env"] = sorted(config.get("Env", []))
    labels = config.get("Labels") or {}
    runtime["upstream"] = {k: v for k, v in labels.items() if k.startswith("org.opencontainers.image.")}
    # Docker Desktop also counts compressed content in Size. Measure unpacked
    # layers via history, using the same Engine for the two images.
    sizes = docker("image", "history", "--platform", PLATFORM, "--human=false",
                   "--no-trunc", "--format", "{{.Size}}", ref)
    return runtime, {
        "layers": len(image["RootFS"]["Layers"]),
        "bytes": sum(map(int, sizes.splitlines())),
        "desktopBytes": image["Size"],
    }


def verify_alloy(a, b, prior_components, new_components, binary_digest):
    # The exporter and cAdvisor update must retain every registered component.
    if not prior_components or prior_components != new_components:
        raise ValueError("Alloy component imports changed")
    binary = "usr/bin/alloy"
    if a[binary][-1] == b[binary][-1] or b[binary][-1] != binary_digest:
        raise ValueError("Expected the reviewed C77 Alloy executable")
    records = {"alloy.buildinfo.txt", "alloy.packages.txt"}
    for module in ("root", "collector"):
        records.update(f"{module}.{suffix}.txt" for suffix in ("go.mod.after", "go.sum.after", "modules.diff"))
    for name in [binary, *("usr/share/otziv-build/" + r for r in records)]:
        if name not in a or name not in b or a[name][:-1] != b[name][:-1] or not b[name][-1]:
            raise ValueError(f"Alloy file type or metadata changed for {name}")
        # Only the content of the new binary and its generated module records may differ.
        a[name] = b[name]


def compare(component, max_layers, published=False, pull=False):
    base = ROOT / "infrastructure/runtime-security"
    active = json.loads((base / "reviewed-image-activations.json").read_bytes())
    entry, = (e for e in active["images"] if e["component"] == component)
    if component in PUBLISHED:
        generation = PUBLISHED[component]
        filename = f"reviewed-images-{generation}-{component}.json"
        if entry["manifest"]["path"] != f"infrastructure/runtime-security/{filename}":
            raise ValueError(f"Expected the {generation} activation for {component}")
        manifest = json.loads((base / filename).read_bytes())
        source = manifest["images"][0]["candidateBaseRef"]
    else:
        if published:
            raise ValueError(f"No published compact image for {component}")
        source = entry["reference"]
    refs = [source]
    if published:
        refs.append(entry["reference"])
    for ref in refs:
        if not re.fullmatch(r"ghcr\.io/claidd/otziv-security@sha256:[0-9a-f]{64}", ref):
            raise ValueError(f"Invalid registry reference for {component}")
        if pull:
            docker("image", "pull", "--platform", PLATFORM, ref)
    # Resolve the mutable preview tag once, before any of the comparisons.
    tag = f"{PROJECT}-preview-{component}:latest"
    target = refs[-1] if published else docker("image", "inspect", "--format", "{{.Id}}", tag)
    # The containerd image store can report zero for every layer until first use.
    a, previous = filesystem(source, component)
    b, current = filesystem(target, component)
    original, before = inspect(source)
    candidate, after = inspect(target)
    if component == "alloy":
        key = "org.opencontainers.image.version"
        if original["upstream"].get(key) != "1.19.2-otziv.4":
            raise ValueError("Unexpected C72 Alloy parent")
        original["upstream"][key] = "1.19.2-otziv.5"
        verify_alloy(a, b, previous, current, "eec8f9082c76ef8a1b03c518193c93a74dfe787ac48f0346d6fd354ed527363c")
    if original != candidate:
        changes = [k for k in original if original[k] != candidate[k]]
        raise ValueError(f"{component} runtime settings changed: {changes}")
    if after["layers"] > max_layers or not 0 < 2 * after["bytes"] < before["bytes"]:
        raise ValueError(f"{component} layer or size regression: {before} -> {after}")
    changed = sorted(name for name in a.keys() | b.keys() if a.get(name) != b.get(name))
    if changed:
        raise ValueError(f"{component}: {len(changed)} filesystem differences: {changed[:10]}")
    return {"component": component, "entries": len(a), "original": before, "compact": after,
            **({"componentImports": len(current)} if component == "alloy" else {})}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--published", action="store_true", help="Check the CI digests in the activation manifest")
    parser.add_argument("--pull", action="store_true", help="Fetch the pinned registry inputs before comparing")
    parser.add_argument("--component", choices=LAYER_LIMITS, help="Check a single component")
    args = parser.parse_args()
    if args.published and args.component and args.component not in PUBLISHED:
        parser.error(f"No published compact image for {args.component}")
    check_local_engine()
    for service in (PUBLISHED if args.published else LAYER_LIMITS):
        if args.component in (None, service):
            print(json.dumps(compare(service, LAYER_LIMITS[service], args.published, args.pull)), flush=True)
