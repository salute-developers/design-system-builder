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
        self.write("backend-kt/identity-gateway/keycloak/dsbuilder-realm.json", "{}\n")
        self.write("backend-kt/identity-gateway/keycloak/Dockerfile",
                   "FROM keycloak\nCOPY ./identity-gateway/keycloak/dsbuilder-realm.json /realm.json\n")
        self.write("backend-kt/docker-compose.local.yml",
                   'services:\n  keycloak:\n    volumes:\n'
                   '      - "./identity-gateway/keycloak/dsbuilder-realm.json:/realm.json:ro"\n')
        for path in ("backend-kt/build/output", "backend-kt/.env.local", "backend-kt/.gradle/cache"):
            self.write(path, "local secret\n")
        self.write("backend-kt/.env.local.example", "EXAMPLE=value\n")
        self.commit()
        self.destination = self.target / "services/dsbuilder-api"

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
        source = self.destination
        self.assertEqual("original\n", (source / "app/src/main.kt").read_text())
        self.assertFalse((source / "untracked").exists())
        self.assertFalse((source / ".env.local").exists())
        self.assertFalse((source / "build").exists())
        self.assertFalse((source / ".gradle").exists())
        self.assertTrue((source / ".env.local.example").is_file())
        self.assertTrue((source / "gradlew").stat().st_mode & 0o111)
        self.assertTrue((source / "test-fixtures/palette/palette-golden.json").is_file())
        self.assertTrue((source / "authorization/policy.json").is_file())
        before = (self.destination / ".backend-sync.json").stat().st_mtime_ns
        self.assertIn("изменений: 0", self.sync("--apply").stdout)
        self.assertEqual(before, (self.destination / ".backend-sync.json").stat().st_mtime_ns)
        self.sync("--check")

    def test_export_excludes_monorepo_local_core_tests_only(self):
        self.write("backend-kt/scripts/test_local_core_scripts.py", "requires monorepo root\n")
        self.write("backend-kt/scripts/test_normalize_web_api_meta.py", "self-contained\n")
        self.commit()
        self.sync("--apply")
        self.assertFalse((self.destination / "scripts/test_local_core_scripts.py").exists())
        self.assertTrue((self.destination / "scripts/test_normalize_web_api_meta.py").is_file())
        self.sync("--check")

    def test_export_bootstrap_requires_explicit_preview_source(self):
        self.write("backend-kt/bootstrap-base.sh",
                   'WEB_PLUGIN_ARCHIVE="${WEB_PREVIEW_PLUGIN_ZIP:-$ROOT_DIR/local-dev/web-preview/preview-web-plugin.zip}"\n'
                   'python3 "$ROOT_DIR/backend-kt/scripts/normalize_web_api_meta.py"\n')
        self.commit()
        self.sync("--apply")
        bootstrap = (self.destination / "bootstrap-base.sh").read_text()
        self.assertIn('WEB_PLUGIN_ARCHIVE="${WEB_PREVIEW_PLUGIN_ZIP:-}"', bootstrap)
        self.assertIn('$ROOT_DIR/dsbuilder-api/scripts/normalize_web_api_meta.py', bootstrap)
        self.assertNotIn('local-dev/', bootstrap)
        self.sync("--check")

    def test_preview_and_check_do_not_write(self):
        self.sync("--dry-run")
        self.sync("--check", expected=1)
        self.assertFalse(self.destination.exists())
        self.assertFalse((self.target / "services/dsbuilder-auth").exists())

    def test_keycloak_is_separate_and_local_compose_uses_sibling(self):
        self.sync("--apply")
        keycloak = self.target / "services/dsbuilder-auth"
        self.assertFalse((self.destination / "identity-gateway/keycloak").exists())
        self.assertEqual("{}\n", (keycloak / "dsbuilder-realm.json").read_text())
        self.assertIn("COPY ./dsbuilder-realm.json", (keycloak / "Dockerfile.local").read_text())
        self.assertIn("../dsbuilder-auth/dsbuilder-realm.json", (self.destination / "docker-compose.local.yml").read_text())
        self.assertIn("./identity-gateway/keycloak/", (self.source / "backend-kt/docker-compose.local.yml").read_text())
        (keycloak / "meta.json").write_text("corporate\n")
        (keycloak / "Dockerfile").write_text("corporate image\n")
        self.write("backend-kt/identity-gateway/keycloak/dsbuilder-realm.json", '{"updated": true}\n')
        self.commit()
        self.sync("--apply")
        self.assertEqual("corporate\n", (keycloak / "meta.json").read_text())
        self.assertEqual("corporate image\n", (keycloak / "Dockerfile").read_text())
        self.assertIn("updated", (keycloak / "dsbuilder-realm.json").read_text())
        self.sync("--check")

    def test_keycloak_conflict_prevents_backend_update(self):
        self.sync("--apply")
        keycloak = self.target / "services/dsbuilder-auth"
        (keycloak / "dsbuilder-realm.json").write_text("manual\n")
        self.write("backend-kt/app/src/main.kt", "updated\n")
        self.commit()
        self.sync("--apply", expected=2)
        self.assertEqual("original\n", (self.destination / "app/src/main.kt").read_text())
        self.assertEqual("manual\n", (keycloak / "dsbuilder-realm.json").read_text())

    def test_keycloak_dockerfile_name_collision_is_rejected(self):
        self.write("backend-kt/identity-gateway/keycloak/Dockerfile.local", "another image\n")
        self.commit()
        self.sync("--apply", expected=2)
        self.assertFalse(self.destination.exists())
        self.assertFalse((self.target / "services/dsbuilder-auth").exists())

    def test_existing_unmanaged_keycloak_service_is_not_overwritten(self):
        keycloak = self.target / "services/dsbuilder-auth"
        keycloak.mkdir(parents=True)
        (keycloak / "Dockerfile").write_text("corporate\n")
        self.sync("--apply", expected=2)
        self.assertFalse(self.destination.exists())
        self.assertEqual("corporate\n", (keycloak / "Dockerfile").read_text())

    def test_migrates_old_nested_keycloak(self):
        self.sync("--apply")
        keycloak = self.target / "services/dsbuilder-auth"
        (keycloak / ".backend-sync.json").unlink()
        nested = self.destination / "identity-gateway/keycloak"
        nested.parent.mkdir(exist_ok=True)
        keycloak.rename(nested)
        manifest_path = self.destination / ".backend-sync.json"
        manifest = json.loads(manifest_path.read_text())
        for path in nested.rglob("*"):
            if path.is_file():
                import hashlib
                manifest["files"][path.relative_to(self.destination).as_posix()] = {
                    "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
                    "executable": bool(path.stat().st_mode & 0o111),
                }
        manifest["exportRulesVersion"] = 4
        manifest_path.write_text(json.dumps(manifest))
        self.sync("--apply")
        self.assertFalse(nested.exists())
        self.assertTrue((keycloak / "dsbuilder-realm.json").exists())
        self.sync("--check")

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
        self.assertFalse((self.destination / "app/src/main.kt").exists())
        self.assertEqual("owned by target\n", wrapper.read_text())
        self.sync("--ref", first, "--apply")
        self.assertFalse((self.destination / "new.kt").exists())

    def test_manual_changes_unknown_files_and_missing_files_are_preserved(self):
        self.sync("--apply")
        source = self.destination
        manifest = (self.destination / ".backend-sync.json").read_bytes()
        path = source / "app/src/main.kt"
        path.write_text("manual\n")
        self.sync("--apply", expected=2)
        self.assertEqual("manual\n", path.read_text())
        path.write_text("original\n")
        unknown = source / "unknown"
        unknown.write_text("manual\n")
        self.sync("--apply")
        self.assertEqual("manual\n", unknown.read_text())
        unknown.unlink()
        path.unlink()
        self.sync("--apply", expected=2)
        self.assertEqual(manifest, (self.destination / ".backend-sync.json").read_bytes())

    def test_initial_nonempty_source_and_invalid_ref(self):
        source = self.destination
        source.mkdir(parents=True)
        (source / "mine").write_text("keep\n")
        self.sync("--apply", expected=2)
        self.assertEqual("keep\n", (source / "mine").read_text())
        self.sync("--ref", "does-not-exist", "--apply", expected=2)

    def test_new_source_cannot_overwrite_corporate_file(self):
        self.sync("--apply")
        wrapper = self.destination / "Dockerfile"
        wrapper.write_text("corporate\n")
        self.write("backend-kt/Dockerfile", "new source\n")
        self.commit()
        self.sync("--apply", expected=2)
        self.assertEqual("corporate\n", wrapper.read_text())

    def test_directory_file_transitions_and_corporate_directory_conflict(self):
        self.write("backend-kt/docs/page", "page\n")
        self.commit()
        self.sync("--apply")
        (self.source / "backend-kt/docs/page").unlink()
        (self.source / "backend-kt/docs").rmdir()
        self.write("backend-kt/docs", "file\n")
        self.commit()
        self.sync("--apply")
        self.assertEqual("file\n", (self.destination / "docs").read_text())
        (self.source / "backend-kt/docs").unlink()
        self.write("backend-kt/docs/page", "new page\n")
        self.commit()
        self.sync("--apply")
        self.assertEqual("new page\n", (self.destination / "docs/page").read_text())
        (self.destination / "corporate").mkdir()
        (self.destination / "corporate/local").write_text("local\n")
        self.write("backend-kt/corporate", "conflict\n")
        self.commit()
        self.sync("--apply", expected=2)
        self.assertEqual("local\n", (self.destination / "corporate/local").read_text())
        self.assertFalse((self.destination / "corporate/corporate").exists())

    def test_build_artifacts_and_runtime_files_survive_update(self):
        self.sync("--apply")
        for name in [".gradle/cache", "app/build/local.jar", ".env"]:
            path = self.destination / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text("local\n")
        self.write("backend-kt/app/src/main.kt", "updated\n")
        self.commit()
        self.sync("--apply")
        for name in [".gradle/cache", "app/build/local.jar", ".env"]:
            self.assertEqual("local\n", (self.destination / name).read_text())
        self.sync("--check")

    def test_external_sources_are_not_exported(self):
        self.write("authorization/policy.json", "external policy\n")
        self.write("js/apps/client/src/modules/palette/fixtures/palette-golden.json", "client\n")
        self.commit()
        self.sync("--apply")
        self.assertEqual("{}\n", (self.destination / "authorization/policy.json").read_text())
        self.assertFalse((self.destination / "js").exists())

    def test_source_app_dockerfiles_are_preserved(self):
        self.write("backend-kt/app/Dockerfile", "source image\n")
        self.write("backend-kt/app/Dockerfile.local", "local image\n")
        self.commit()
        self.sync("--apply")
        self.assertTrue((self.destination / "app/Dockerfile").is_file())
        self.assertTrue((self.destination / "app/Dockerfile.local").is_file())

    def test_public_certificate_uses_crt_and_migrates_removed_pem(self):
        self.write("backend-kt/app/certs/russian_trusted_root_ca.pem", "public CA\n")
        self.write("backend-kt/app/Dockerfile.local", "ENV AI_CA_PATH=/app/certs/russian_trusted_root_ca.pem\n")
        self.commit()
        self.sync("--apply")
        cert = self.destination / "app/certs/russian_trusted_root_ca.crt"
        self.assertEqual("public CA\n", cert.read_text())
        self.assertIn("russian_trusted_root_ca.crt", (self.destination / "app/Dockerfile.local").read_text())
        self.assertFalse(cert.with_suffix(".pem").exists())
        manifest_path = self.destination / ".backend-sync.json"
        manifest = json.loads(manifest_path.read_text())
        manifest["files"]["app/certs/russian_trusted_root_ca.pem"] = manifest["files"].pop(
            "app/certs/russian_trusted_root_ca.crt")
        manifest_path.write_text(json.dumps(manifest))
        cert.unlink()
        self.sync("--apply")
        self.assertEqual("public CA\n", cert.read_text())
        self.sync("--check")

    def test_both_certificate_names_are_rejected_before_writing(self):
        self.write("backend-kt/app/certs/russian_trusted_root_ca.pem", "old public CA\n")
        self.write("backend-kt/app/certs/russian_trusted_root_ca.crt", "new public CA\n")
        self.commit()
        self.sync("--apply", expected=2)
        self.assertFalse(self.destination.exists())

    def test_symlinks_and_incomplete_operation_are_rejected(self):
        (self.target / "services").symlink_to(self.source, target_is_directory=True)
        self.sync("--apply", expected=2)
        (self.target / "services").unlink()
        self.sync("--apply")
        lock = self.destination.parent / ".backend-kt-sync-lock"
        lock.mkdir()
        self.sync("--check", expected=2)
        lock.rmdir()
        (self.destination / "link").symlink_to(self.source)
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
        self.assertFalse((self.destination.parent / ".backend-kt-sync-lock").exists())
        self.sync("--check")

    def test_second_service_write_failure_rolls_back_both(self):
        self.sync("--apply")
        loader = importlib.machinery.SourceFileLoader("sync_backend_pair", str(SCRIPT))
        module = importlib.util.module_from_spec(importlib.util.spec_from_loader(loader.name, loader))
        loader.exec_module(module)
        staged = self.root / "staged"
        staged.mkdir()
        (staged / "new").write_text("new\n")
        keycloak = self.target / "services/dsbuilder-auth"
        before = {path: module.inventory(path) for path in (self.destination, keycloak)}
        original = Path.rename

        def fail_second(path, target):
            if path.name == "incoming" and path.parent.name == "dsbuilder-auth":
                raise OSError("simulated second service failure")
            return original(path, target)

        with patch.object(Path, "rename", fail_second), self.assertRaises(OSError):
            module.replace(self.destination, staged, "{}", [(keycloak, staged, "{}")])
        for path, files in before.items():
            self.assertEqual(files, module.inventory(path))
        self.assertFalse((self.destination.parent / ".backend-kt-sync-lock").exists())
        self.sync("--check")


if __name__ == "__main__":
    unittest.main()
