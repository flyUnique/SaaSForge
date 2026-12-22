#!/usr/bin/env python3
"""Prepare local images whose data stays in the container writable layer."""

import argparse
import copy
import hashlib
import io
import json
from pathlib import Path
import subprocess
import sys
import tarfile
import tempfile


def rewrite_archive(source: Path, destination: Path, tag: str) -> None:
    """Keep Docker filesystem layers and startup metadata, remove VOLUME only."""
    with tarfile.open(source) as original:
        manifest = json.load(original.extractfile("manifest.json"))
        if len(manifest) != 1:
            raise ValueError("Expected one resolved image in the Docker archive")
        entry = copy.deepcopy(manifest[0])
        configuration = json.load(original.extractfile(entry["Config"]))
        for key in ("config", "container_config"):
            if isinstance(configuration.get(key), dict):
                configuration[key].pop("Volumes", None)
        encoded = json.dumps(configuration, separators=(",", ":"), ensure_ascii=False).encode()
        config_path = "blobs/sha256/" + hashlib.sha256(encoded).hexdigest()
        entry["Config"] = config_path
        entry["RepoTags"] = [tag]
        # Docker's compatibility manifest uses the same original layer blobs.
        # Omit the OCI index, whose descriptors still refer to the vendor config.
        required = set(entry["Layers"])
        with tarfile.open(destination, "w") as output:
            for member in original:
                if member.name in required:
                    if not member.isfile():
                        raise ValueError("Expected regular image layer blobs")
                    output.addfile(member, original.extractfile(member))
                    required.remove(member.name)
            if required:
                raise ValueError("Image archive is missing filesystem layers")
            for name, data in ((config_path, encoded),
                               ("manifest.json", json.dumps([entry]).encode())):
                info = tarfile.TarInfo(name)
                info.size = len(data)
                info.mode = 0o644
                output.addfile(info, io.BytesIO(data))


def inspect_image(image: str, platform=None):
    command = ["docker", "image", "inspect"]
    if platform:
        command.extend(["--platform", platform])
    result = subprocess.run([*command, image],
                            capture_output=True, text=True)
    if result.returncode:
        return None
    return json.loads(result.stdout)[0]


def storage_config(image):
    config = copy.deepcopy(image["Config"])
    config.pop("Volumes", None)
    return config


def same_image(source, target) -> bool:
    return (target is not None
            and not target["Config"].get("Volumes")
            and source["RootFS"] == target["RootFS"]
            and storage_config(source) == storage_config(target)
            and source.get("Architecture") == target.get("Architecture")
            and source.get("Os") == target.get("Os"))


def prepare_image(source_name: str, target_name: str, platform=None) -> None:
    platform_options = ["--platform", platform] if platform else []
    source = inspect_image(source_name, platform)
    if source is None:
        subprocess.run(["docker", "image", "pull", *platform_options, source_name], check=True,
                       stdout=sys.stderr)
        source = inspect_image(source_name, platform)
    if source is None:
        raise RuntimeError("Source image could not be resolved")
    if same_image(source, inspect_image(target_name, platform)):
        return
    print("[local-image] Preparing " + target_name, file=sys.stderr, flush=True)
    if not source["Config"].get("Volumes"):
        subprocess.run(["docker", "image", "tag", source_name, target_name], check=True)
    else:
        with tempfile.TemporaryDirectory(prefix="saasforge-local-image-") as directory:
            archive = Path(directory) / "source.tar"
            rewritten = Path(directory) / "container-storage.tar"
            subprocess.run(["docker", "image", "save", *platform_options, "--output", str(archive), source_name],
                           check=True)
            rewrite_archive(archive, rewritten, target_name)
            subprocess.run(["docker", "image", "load", "--quiet", "--input", str(rewritten)],
                           check=True, stdout=sys.stderr)
    if not same_image(source, inspect_image(target_name, platform)):
        raise RuntimeError("Local image changed startup metadata or filesystem layers")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source_image")
    parser.add_argument("local_image")
    parser.add_argument("--platform")
    arguments = parser.parse_args()
    prepare_image(arguments.source_image, arguments.local_image, arguments.platform)
