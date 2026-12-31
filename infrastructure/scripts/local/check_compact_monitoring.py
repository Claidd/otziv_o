"""Compare two local Compose builds to their pinned inputs, without starting them."""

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


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True).strip()


def check_local_engine():
    endpoint = docker("context", "inspect", "--format", "{{.Endpoints.docker.Host}}")
    if not os.environ.get("DOCKER_CONTEXT"):
        endpoint = os.environ.get("DOCKER_HOST") or endpoint
    if not endpoint.startswith(("unix://", "npipe://")):
        raise RuntimeError("Select a local Docker socket for this check")


def fingerprint(archive):
    """Stream hashes and filesystem metadata. Never extract the rootfs onto the host."""
    result = {}
    for member in archive:
        digest = None
        if member.isfile():
            with archive.extractfile(member) as stream:
                hasher = hashlib.sha256()
                for block in iter(lambda: stream.read(1024 * 1024), b""):
                    hasher.update(block)
                digest = hasher.hexdigest()
        attrs = {k: v for k, v in member.pax_headers.items() if ".xattr." in k}
        result[member.name] = (member.type, member.mode, member.uid, member.gid,
                               member.linkname, attrs, digest)
    return result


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
            if proc.wait() != 0 or not result:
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


def compare(component, max_layers):
    compose = (ROOT / "compose.prod-local.yaml").read_text(encoding="utf-8")
    match = re.search(rf"^  {component}:\n    image: (\S+@sha256:[0-9a-f]{{64}})$", compose, re.M)
    if not match:
        raise ValueError(f"Missing pinned {component} image in compose.prod-local.yaml")
    source = match[1]
    # Resolve the mutable preview tag once, before any of the comparisons.
    tag = f"{PROJECT}-preview-{component}:latest"
    target = docker("image", "inspect", "--format", "{{.Id}}", tag)
    # The containerd image store can report zero for every layer until first use.
    a, b = filesystem(source, component), filesystem(target, component)
    original, before = inspect(source)
    candidate, after = inspect(target)
    if original != candidate:
        changes = [k for k in original if original[k] != candidate[k]]
        raise ValueError(f"{component} runtime settings changed: {changes}")
    if after["layers"] > max_layers or not 0 < 2 * after["bytes"] < before["bytes"]:
        raise ValueError(f"{component} layer or size regression: {before} -> {after}")
    changed = sorted(name for name in a.keys() | b.keys() if a.get(name) != b.get(name))
    if changed:
        raise ValueError(f"{component}: {len(changed)} filesystem differences: {changed[:10]}")
    return {"component": component, "entries": len(a), "original": before, "compact": after}


if __name__ == "__main__":
    check_local_engine()
    # BuildKit records Grafana's WORKDIR as a fourth layer (4 KiB on Desktop).
    for service, limit in (("grafana", 4), ("alloy", 2)):
        print(json.dumps(compare(service, limit)), flush=True)
