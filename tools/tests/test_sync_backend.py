"""Проверки синхронизации на независимых временных Git-репозиториях."""

import importlib.machinery
import importlib.util
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch


SCRIPT = Path(__file__).resolve().parents[1] / "sync-backend"
FIXTURE = "backend-kt/test-fixtures/palette/palette-golden.json"


class SyncBackendTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.source = self.root / "origin"
        self.target = self.root / "target"
        for directory in (self.source, self.target):
            directory.mkdir()
            self.git(directory, "init", "-q")
        (self.source / "tools").mkdir()
        shutil.copy2(SCRIPT, self.source / "tools/sync-backend")
        self.write("backend-kt/gradlew", "#!/bin/sh\n")
        (self.source / "backend-kt/gradlew").chmod(0o755)
        self.write("backend-kt/authorization/policy.json", "{}\n")
        self.write(FIXTURE, "[]\n")
        self.write("backend-kt/app/src/main.kt", "original\n")
        for path in ("backend-kt/build/output", "backend-kt/.env.local", "backend-kt/.gradle/cache"):
            self.write(path, "local secret\n")
        self.write("backend-kt/.env.local.example", "EXAMPLE=value\n")
        self.commit()
        self.destination = self.target / "services/backend"

    def git(self, directory, *args):
        return subprocess.check_output(["git", "-C", str(directory), *args], stderr=subprocess.PIPE)

    def write(self, name, content):
        path = self.source / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content)

    def commit(self):
        self.git(self.source, "add", "--all")
        self.git(self.source, "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
                 "commit", "-qm", "fixture")
        return self.git(self.source, "rev-parse", "HEAD").decode().strip()

    def sync(self, *args, expected=0):
        result = subprocess.run([str(self.source / "tools/sync-backend"), "--target", str(self.target),
                                 *args], text=True, capture_output=True)
        self.assertEqual(expected, result.returncode, result.stdout + result.stderr)
        return result

    def test_export_commit_exclusions_modes_and_repeat(self):
        self.write("backend-kt/app/src/main.kt", "uncommitted\n")
        self.write("backend-kt/untracked", "untracked\n")
        self.sync("--apply")
        source = self.destination / "source"
        self.assertEqual("original\n", (source / "backend-kt/app/src/main.kt").read_text())
        self.assertFalse((source / "backend-kt/untracked").exists())
        self.assertFalse((source / "backend-kt/.env.local").exists())
        self.assertFalse((source / "backend-kt/build").exists())
        self.assertFalse((source / "backend-kt/.gradle").exists())
        self.assertTrue((source / "backend-kt/.env.local.example").is_file())
        self.assertTrue((source / "backend-kt/gradlew").stat().st_mode & 0o111)
        self.assertTrue((source / FIXTURE).is_file())
        self.assertTrue((source / "backend-kt/authorization/policy.json").is_file())
        before = (self.destination / ".backend-sync.json").stat().st_mtime_ns
        self.assertIn("изменений: 0", self.sync("--apply").stdout)
        self.assertEqual(before, (self.destination / ".backend-sync.json").stat().st_mtime_ns)
        self.sync("--check")

    def test_preview_and_check_do_not_write(self):
        self.sync("--dry-run")
        self.sync("--check", expected=1)
        self.assertFalse(self.destination.exists())

    def test_updates_deletions_wrapper_and_old_ref(self):
        first = self.git(self.source, "rev-parse", "HEAD").decode().strip()
        self.sync("--apply")
        wrapper = self.destination / "Dockerfile"
        wrapper.write_text("owned by target\n")
        (self.source / "backend-kt/app/src/main.kt").unlink()
        self.write("backend-kt/new.kt", "new\n")
        self.commit()
        self.sync("--check", expected=1)
        self.sync("--apply")
        self.assertFalse((self.destination / "source/backend-kt/app/src/main.kt").exists())
        self.assertEqual("owned by target\n", wrapper.read_text())
        self.sync("--ref", first, "--apply")
        self.assertFalse((self.destination / "source/backend-kt/new.kt").exists())

    def test_manual_changes_unknown_files_and_missing_files_are_preserved(self):
        self.sync("--apply")
        source = self.destination / "source"
        manifest = (self.destination / ".backend-sync.json").read_bytes()
        path = source / "backend-kt/app/src/main.kt"
        path.write_text("manual\n")
        self.sync("--apply", expected=2)
        self.assertEqual("manual\n", path.read_text())
        path.write_text("original\n")
        unknown = source / "unknown"
        unknown.write_text("manual\n")
        self.sync("--apply", expected=2)
        unknown.unlink()
        path.unlink()
        self.sync("--apply", expected=2)
        self.assertEqual(manifest, (self.destination / ".backend-sync.json").read_bytes())

    def test_initial_nonempty_source_and_invalid_ref(self):
        source = self.destination / "source"
        source.mkdir(parents=True)
        (source / "mine").write_text("keep\n")
        self.sync("--apply", expected=2)
        self.assertEqual("keep\n", (source / "mine").read_text())
        self.sync("--ref", "does-not-exist", "--apply", expected=2)

    def test_previous_layout_is_removed_and_external_sources_are_not_exported(self):
        self.write("authorization/policy.json", "old external policy\n")
        self.write("js/apps/client/src/modules/palette/fixtures/palette-golden.json", "client\n")
        self.commit()
        self.sync("--apply")
        source = self.destination / "source"
        self.assertFalse((source / "authorization").exists())
        self.assertFalse((source / "js").exists())
        # Моделируем существующую поставку с правилами версии 1.
        old = source / "authorization/policy.json"
        old.parent.mkdir()
        old.write_text("old external policy\n")
        manifest_path = self.destination / ".backend-sync.json"
        manifest = json.loads(manifest_path.read_text())
        import hashlib
        manifest["exportRulesVersion"] = 1
        manifest["files"]["authorization/policy.json"] = {
            "sha256": hashlib.sha256(old.read_bytes()).hexdigest(), "executable": False,
        }
        manifest_path.write_text(json.dumps(manifest))
        self.sync("--apply")
        self.assertFalse((source / "authorization").exists())
        self.sync("--check")

    def test_symlinks_and_incomplete_operation_are_rejected(self):
        (self.target / "services").symlink_to(self.source, target_is_directory=True)
        self.sync("--apply", expected=2)
        (self.target / "services").unlink()
        self.sync("--apply")
        lock = self.destination / ".backend-sync-lock"
        lock.mkdir()
        self.sync("--check", expected=2)
        lock.rmdir()
        (self.destination / "source/link").symlink_to(self.source)
        self.sync("--apply", expected=2)

    def test_source_symlink_is_rejected(self):
        (self.source / "backend-kt/link").symlink_to("../../outside")
        self.commit()
        self.sync("--apply", expected=2)
        self.assertFalse(self.destination.exists())

    def test_write_failure_restores_previous_pair(self):
        self.sync("--apply")
        manifest = (self.destination / ".backend-sync.json").read_bytes()
        loader = importlib.machinery.SourceFileLoader("sync_backend", str(SCRIPT))
        module = importlib.util.module_from_spec(importlib.util.spec_from_loader(loader.name, loader))
        loader.exec_module(module)
        staged = self.root / "staged"
        staged.mkdir()
        (staged / "new").write_text("new\n")
        original = Path.rename

        def fail_incoming(path, target):
            if path.name == "incoming":
                raise OSError("simulated write failure")
            return original(path, target)

        with patch.object(Path, "rename", fail_incoming), self.assertRaises(OSError):
            module.replace(self.destination, staged, json.dumps({}))
        self.assertEqual(manifest, (self.destination / ".backend-sync.json").read_bytes())
        self.assertFalse((self.destination / ".backend-sync-lock").exists())
        self.sync("--check")


if __name__ == "__main__":
    unittest.main()
