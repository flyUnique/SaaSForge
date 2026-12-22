"""Real local filesystem contract for the shipped, unprivileged E2B helper."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

HELPER = Path(__file__).parents[2] / "main/resources/e2b/helpers/file_io.py"


class FileMutationContractTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)

    def invoke(self, action, path, **options):
        result = subprocess.run([sys.executable, "-I", str(HELPER)],
                                input=json.dumps(dict(action=action, path=str(path), **options)),
                                text=True, capture_output=True, check=True, timeout=5)
        return json.loads(result.stdout)

    def test_mkdir_without_parents_does_not_create_missing_parent(self):
        result = self.invoke("mkdir", self.root / "missing/child", createParents=False)
        self.assertEqual("FILE_NOT_FOUND", result.get("error"))
        self.assertFalse(result["acceptanceUnknown"])
        self.assertFalse((self.root / "missing").exists())
        self.assertEqual({}, self.invoke("mkdir", self.root / "missing/child", createParents=True))
        self.assertTrue((self.root / "missing/child").is_dir())

    def test_empty_final_write_creates_and_truncates_empty_files(self):
        target = self.root / "empty"
        request = dict(offset=0, data="", final=True,
                       wholeDigest="sha256:e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")
        self.assertEqual({"writtenBytes": 0}, self.invoke("write", target, **request))
        self.assertEqual(b"", target.read_bytes())
        target.write_bytes(b"old content")
        self.assertEqual({"writtenBytes": 0}, self.invoke("write", target, **request))
        self.assertEqual(b"", target.read_bytes())

    def test_nonrecursive_remove_preserves_nonempty_directory(self):
        directory = self.root / "directory"
        directory.mkdir()
        (directory / "child").write_text("keep")
        result = self.invoke("remove", directory, recursive=False)
        self.assertEqual("DIRECTORY_NOT_EMPTY", result.get("error"))
        self.assertFalse(result["acceptanceUnknown"])
        self.assertEqual("keep", (directory / "child").read_text())
        self.assertEqual({}, self.invoke("remove", directory, recursive=True))
        self.assertFalse(directory.exists())

    def test_move_replacement_flag_preserves_both_files_when_false(self):
        source, target = self.root / "source", self.root / "target"
        source.write_text("source")
        target.write_text("target")
        result = self.invoke("move", source, target=str(target), replaceExisting=False)
        self.assertEqual("FILE_ALREADY_EXISTS", result.get("error"))
        self.assertFalse(result["acceptanceUnknown"])
        self.assertEqual("source", source.read_text())
        self.assertEqual("target", target.read_text())
        self.assertEqual({}, self.invoke("move", source, target=str(target), replaceExisting=True))
        self.assertFalse(source.exists())
        self.assertEqual("source", target.read_text())

    def test_move_without_replacement_supports_directory_and_dangling_target_symlink(self):
        source, target = self.root / "source", self.root / "target"
        source.mkdir()
        (source / "child").write_text("keep")
        target.symlink_to(self.root / "missing")
        result = self.invoke("move", source, target=str(target), replaceExisting=False)
        self.assertEqual("FILE_ALREADY_EXISTS", result.get("error"))
        self.assertTrue(target.is_symlink())
        target.unlink()
        self.assertEqual({}, self.invoke("move", source, target=str(target), replaceExisting=False))
        self.assertEqual("keep", (target / "child").read_text())

    def test_nonempty_directory_replacement_fails_without_partial_copy_or_delete(self):
        source, target = self.root / "source", self.root / "target"
        source.mkdir()
        target.mkdir()
        (source / "a").write_text("a")
        (target / "b").write_text("b")
        result = self.invoke("move", source, target=str(target), replaceExisting=True)
        self.assertIn(result.get("error"), ("DIRECTORY_NOT_EMPTY", "FILE_ALREADY_EXISTS"))
        self.assertFalse(result["acceptanceUnknown"])
        self.assertEqual("a", (source / "a").read_text())
        self.assertEqual("b", (target / "b").read_text())

    def test_recursive_remove_unlinks_symlink_without_deleting_referent(self):
        target, link = self.root / "target", self.root / "link"
        target.mkdir()
        (target / "keep").write_text("keep")
        link.symlink_to(target)
        self.assertEqual({}, self.invoke("remove", link, recursive=True))
        self.assertEqual("keep", (target / "keep").read_text())

    @unittest.skipUnless(sys.platform == "linux" and Path("/dev/shm").is_dir(), "Linux separate shared-memory mount")
    def test_cross_device_move_fails_without_copying_or_deleting(self):
        target_directory = tempfile.TemporaryDirectory(dir="/dev/shm")
        self.addCleanup(target_directory.cleanup)
        target = Path(target_directory.name) / "target"
        if self.root.stat().st_dev == target.parent.stat().st_dev:
            self.skipTest("requires two filesystem devices")
        source = self.root / "source"
        source.write_text("source")
        for replace in (False, True):
            result = self.invoke("move", source, target=str(target), replaceExisting=replace)
            self.assertEqual("CROSS_DEVICE_MOVE_UNSUPPORTED", result.get("error"))
            self.assertFalse(result["acceptanceUnknown"])
            self.assertEqual("source", source.read_text())
            self.assertFalse(target.exists())


if __name__ == "__main__":
    unittest.main()
