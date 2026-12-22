import copy
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import tarfile
import tempfile
import unittest
from unittest.mock import patch


MODULE_PATH = Path(__file__).resolve().parents[1] / "lib/local-component-images.py"
spec = importlib.util.spec_from_file_location("local_component_images", MODULE_PATH)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class LocalComponentImageArchiveTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.source = Path(self.directory.name) / "source.tar"
        self.destination = Path(self.directory.name) / "container.tar"
        self.layer = b"exact original filesystem layer\x00\xff"
        self.configuration = {
            "architecture": "arm64", "os": "linux",
            "config": {
                "Env": ["PATH=/usr/local/bin:/usr/bin", "CONFIG=a value with spaces"],
                "Entrypoint": ["docker-entrypoint.sh"], "Cmd": ["server", ""],
                "User": "appuser", "WorkingDir": "/data",
                "ExposedPorts": {"6379/tcp": {}}, "StopSignal": "SIGINT",
                "Healthcheck": {"Test": ["CMD", "probe"], "Interval": 5000000000},
                "Volumes": {"/data": {}}, "Labels": {"vendor": "unchanged"},
            },
            "container_config": {"Volumes": {"/data": {}}},
            "rootfs": {"type": "layers", "diff_ids": ["sha256:original-layer"]},
            "history": [{"created_by": "vendor build"}],
        }

    def archive(self, entries=1):
        manifest = [{"Config": "blobs/sha256/original-config", "RepoTags": ["vendor:tag"],
                     "Layers": ["blobs/sha256/original-layer"]}] * entries
        with tarfile.open(self.source, "w") as archive:
            for name, data in {
                "manifest.json": json.dumps(manifest).encode(),
                "index.json": b'{"schemaVersion":2}',
                "oci-layout": b'{"imageLayoutVersion":"1.0.0"}',
                "blobs/sha256/original-config": json.dumps(self.configuration).encode(),
                "blobs/sha256/original-layer": self.layer,
            }.items():
                info = tarfile.TarInfo(name)
                info.size = len(data)
                archive.addfile(info, io.BytesIO(data))

    def rewrite(self):
        module.rewrite_archive(self.source, self.destination, "saasforge-local/probe:container-storage")
        with tarfile.open(self.destination) as archive:
            manifest = json.load(archive.extractfile("manifest.json"))
            config = json.load(archive.extractfile(manifest[0]["Config"]))
        return manifest, config

    def test_removes_volume_declarations_without_changing_startup_or_platform(self):
        self.archive()
        manifest, config = self.rewrite()
        expected = copy.deepcopy(self.configuration)
        del expected["config"]["Volumes"]
        del expected["container_config"]["Volumes"]
        self.assertEqual(config, expected)
        self.assertEqual(manifest[0]["RepoTags"], ["saasforge-local/probe:container-storage"])

    def test_preserves_filesystem_bytes_and_source_archive(self):
        self.archive()
        before = self.source.read_bytes()
        manifest, config = self.rewrite()
        self.assertEqual(self.source.read_bytes(), before)
        self.assertEqual(config["rootfs"], self.configuration["rootfs"])
        with tarfile.open(self.destination) as archive:
            self.assertEqual(archive.extractfile(manifest[0]["Layers"][0]).read(), self.layer)
            config_bytes = archive.extractfile(manifest[0]["Config"]).read()
            self.assertIn(hashlib.sha256(config_bytes).hexdigest(), manifest[0]["Config"])
            self.assertNotIn("index.json", archive.getnames())
            self.assertNotIn("oci-layout", archive.getnames())

    def test_rejects_ambiguous_image_archives(self):
        self.archive(entries=2)
        with self.assertRaises(ValueError):
            self.rewrite()

    def test_cached_image_requires_original_filesystem_and_startup_configuration(self):
        source = {"Config": self.configuration["config"],
                  "RootFS": {"Layers": ["sha256:original"]},
                  "Architecture": "arm64", "Os": "linux"}
        target = copy.deepcopy(source)
        del target["Config"]["Volumes"]
        self.assertTrue(module.same_image(source, target))
        for group, key, changed in (("Config", "Cmd", ["different-server"]),
                                    ("Config", "Env", ["different=configuration"]),
                                    ("RootFS", "Layers", ["sha256:different"])):
            altered = copy.deepcopy(target)
            altered[group][key] = changed
            self.assertFalse(module.same_image(source, altered))

    def test_platform_is_explicit_in_image_inspection(self):
        with patch.object(module.subprocess, "run") as run:
            run.return_value.returncode = 0
            run.return_value.stdout = '[{"Architecture":"amd64"}]'
            self.assertEqual(module.inspect_image("vendor:tag", "linux/amd64"),
                             {"Architecture": "amd64"})
            self.assertEqual(run.call_args.args[0],
                             ["docker", "image", "inspect", "--platform", "linux/amd64", "vendor:tag"])


if __name__ == "__main__":
    unittest.main()
