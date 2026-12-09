import importlib.util
import unittest
import contextlib
import hashlib
import io
import json
import tempfile
from unittest.mock import patch
import zipfile
from pathlib import Path

SPEC = importlib.util.spec_from_file_location("ksu_build", Path(__file__).parents[1] / "build.py")
BUILD = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(BUILD)


class CloudReleaseTests(unittest.TestCase):
    def test_semver_maps_to_monotonic_manager_version_code(self):
        self.assertEqual(BUILD.version_code("v0.3.0"), 3000)
        self.assertGreater(BUILD.version_code("v0.3.1"), BUILD.version_code("v0.3.0"))
        self.assertGreater(BUILD.version_code("v1.0.0"), BUILD.version_code("v0.99.99"))

    def test_rejects_invalid_semver(self):
        for value in ("0.3", "latest", "v1.0.0-beta", "v1000.0.0"):
            with self.subTest(value=value), self.assertRaises(ValueError):
                BUILD.version_code(value)

    def test_manager_update_json_and_module_prop_are_consistent(self):
        repository = "alice/xhs-module"
        update_url = f"https://github.com/{repository}/releases/latest/download/update.json"
        zip_url = f"https://github.com/{repository}/releases/download/v0.3.0/xhs-kernelsu-data-probe-v0.3.0.zip"
        content = b"valid module zip bytes"
        notes_url = f"https://github.com/{repository}/releases/download/v0.3.0/changelog.md"
        manifest = BUILD.release_manifest("v0.3.0", zip_url, notes_url, content)
        self.assertEqual(set(manifest), {"version", "versionCode", "zipUrl", "changelog", "sha256"})
        self.assertEqual(manifest["versionCode"], 3000)
        self.assertEqual(manifest["sha256"], BUILD.hashlib.sha256(content).hexdigest())
        self.assertEqual(manifest["changelog"], notes_url)
        source = (Path(__file__).parents[1] / "module.prop").read_text(encoding="utf-8")
        prop = BUILD.render_module_prop(source, "v0.3.0", update_url)
        self.assertIn("versionCode=3000", prop)
        self.assertIn("updateJson=" + update_url, prop)
        self.assertEqual(sum(line.startswith("version=") for line in prop.splitlines()), 1)
        self.assertNotIn("\r", prop)

    def test_update_urls_are_https_and_release_scoped(self):
        invalid_zip = (
            "http://github.com/a/b/releases/download/v1.0.0/x.zip",
            "https://example.com/a.zip",
            "https://github.com/a/b/archive/main.zip",
        )
        for url in invalid_zip:
            with self.subTest(url=url), self.assertRaises(ValueError):
                BUILD.release_manifest("v1.0.0", url, "", b"x")
        with self.assertRaises(ValueError):
            BUILD.render_module_prop("id=x\n", "v1.0.0", "https://evil.example/update.json")

    def test_cloud_build_embeds_repo_bound_update_manifest(self):
        result = BUILD.release_manifest('v0.3.1', 'https://github.com/alice/xhs-kernelsu-data-probe/releases/download/v0.3.1/xhs-kernelsu-data-probe-v0.3.1.zip', 'https://github.com/alice/xhs-kernelsu-data-probe/releases/download/v0.3.1/changelog.md', b'zip')
        self.assertEqual(result['versionCode'], 3001)
        self.assertIn('github.com/alice/xhs-kernelsu-data-probe/releases/latest/download/update.json',
                      BUILD.render_module_prop((BUILD.MODULE / 'module.prop').read_text(encoding='utf-8'), 'v0.3.1', 'https://github.com/alice/xhs-kernelsu-data-probe/releases/latest/download/update.json'))

    def test_invalid_owner_and_repository_are_rejected(self):
        for value in ('owner/repo/extra','../repo','owner/../repo','owner;whoami/repo','owner/.','owner/..','owner/repo.'):
            with self.subTest(value=value), self.assertRaises(SystemExit):
                BUILD.build('v0.3.1', value)

    def test_manifest_rejects_mismatched_release_and_notes(self):
        zip_url = 'https://github.com/alice/module/releases/download/v0.3.0/module.zip'
        notes_url = 'https://github.com/alice/module/releases/download/v0.3.0/changelog.md'
        with self.assertRaises(ValueError):
            BUILD.release_manifest('v0.3.1', zip_url, notes_url, b'x')
        for notes in ('plain text', 'https://github.com/bob/other/releases/download/v0.3.0/changelog.md'):
            with self.subTest(notes=notes), self.assertRaises(ValueError):
                BUILD.release_manifest('v0.3.0', zip_url, notes, b'x')

    def test_cloud_package_has_downloadable_notes_and_matching_hash(self):
        with tempfile.TemporaryDirectory() as task_dir:
            root = Path(task_dir)
            module = root / 'module'
            module.mkdir()
            (module / 'module.prop').write_text('id=xhs_local_data_probe\nversion=v0.2.0\nversionCode=200\n', encoding='utf-8')
            for filename in BUILD.FILES:
                target = module / filename
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text('#!/system/bin/sh\n' if filename.endswith('.sh') else 'test', encoding='utf-8')
            apk = root / 'probe.apk'
            with zipfile.ZipFile(apk, 'w') as archive:
                archive.writestr('AndroidManifest.xml', b'manifest')
                archive.writestr('classes.dex', b' '.join((b'local/xhs/dataprobe/RootProbe;', b'local/xhs/dataprobe/Snapshot;', b'local/xhs/dataprobe/ReportDiff;', b'local/xhs/dataprobe/NoteMonitor;', b'local/xhs/dataprobe/InteractionCacheProbe;', b'local/xhs/dataprobe/KnownAccountLookup;', b'local/xhs/dataprobe/ScanInventory;', b'local/xhs/dataprobe/ModuleInfo;', b'local/xhs/dataprobe/CloudUpdate;', b'local/xhs/dataprobe/ReportView;', b'local/xhs/dataprobe/DirectIngest;', b'local/xhs/dataprobe/DirectState;', b'local/xhs/dataprobe/LanConsole;', b'local/xhs/dataprobe/LanCrypto;', b'local/xhs/dataprobe/LanReaderStartup;', b'local/xhs/dataprobe/DirectConfig;', b'kernelEnvironment')))
            with patch.object(BUILD, 'MODULE', module), patch.object(BUILD, 'APK', apk), patch.object(BUILD, 'runtime_binary', return_value=apk), contextlib.redirect_stdout(io.StringIO()):
                BUILD.build('v0.3.0', 'alice/module', 'Test release notes')
            manifest = json.loads((module / 'dist/update.json').read_text(encoding='utf-8'))
            packaged = module / 'dist/xhs-kernelsu-data-probe-v0.3.0.zip'
            self.assertEqual(manifest['sha256'], hashlib.sha256(packaged.read_bytes()).hexdigest())
            self.assertEqual(manifest['changelog'], 'https://github.com/alice/module/releases/download/v0.3.0/changelog.md')
            self.assertIn('Test release notes', (module / 'dist/changelog.md').read_text(encoding='utf-8'))
            with zipfile.ZipFile(packaged) as archive:
                props = archive.read('module.prop').decode()
                self.assertIn('versionCode=3000', props)
                self.assertIn('updateJson=https://github.com/alice/module/releases/latest/download/update.json', props)

    def test_default_build_keeps_cloud_update_and_only_explicit_no_update_removes_it(self):
        for repository, no_update, expected in ((None, False, 'alice/module'), (None, True, None), ('bob/module', False, 'bob/module')):
            with self.subTest(repository=repository, no_update=no_update), tempfile.TemporaryDirectory() as task_dir:
                root = Path(task_dir)
                module = root / 'module'
                module.mkdir()
                (module / 'module.prop').write_text('id=xhs_local_data_probe\nversion=v0.4.3\nupdateJson=https://github.com/alice/module/releases/latest/download/update.json\n', encoding='utf-8')
                for filename in BUILD.FILES:
                    target = module / filename
                    target.parent.mkdir(parents=True, exist_ok=True)
                    target.write_text('#!/system/bin/sh\n' if filename.endswith('.sh') else 'fixture', encoding='utf-8')
                apk = root / 'probe.apk'
                with zipfile.ZipFile(apk, 'w') as archive:
                    archive.writestr('AndroidManifest.xml', b'manifest')
                    names = ('RootProbe', 'Snapshot', 'ReportDiff', 'NoteMonitor', 'InteractionCacheProbe', 'KnownAccountLookup', 'ScanInventory', 'ModuleInfo', 'CloudUpdate', 'ReportView', 'DirectIngest', 'DirectState', 'LanConsole', 'LanCrypto', 'LanReaderStartup', 'DirectConfig')
                    archive.writestr('classes.dex', b' '.join([('local/xhs/dataprobe/' + name + ';').encode() for name in names] + [b'kernelEnvironment']))
                with patch.object(BUILD, 'MODULE', module), patch.object(BUILD, 'APK', apk), patch.object(BUILD, 'runtime_binary', return_value=apk), contextlib.redirect_stdout(io.StringIO()):
                    BUILD.build(repository=repository, no_update=no_update)
                with zipfile.ZipFile(module / 'dist/xhs-kernelsu-data-probe-v0.4.3.zip') as archive:
                    props = archive.read('module.prop').decode()
                if expected:
                    self.assertIn(f'updateJson=https://github.com/{expected}/releases/latest/download/update.json', props)
                    self.assertTrue((module / 'dist/update.json').exists())
                else:
                    self.assertNotIn('updateJson=', props)
                    self.assertFalse((module / 'dist/update.json').exists())

    def test_invalid_configured_endpoint_is_not_silently_packaged(self):
        for endpoint in ('https://example.com/update.json', 'https://github.com/alice/module/archive/update.json'):
            with self.subTest(endpoint=endpoint), self.assertRaises(ValueError):
                BUILD.configured_repository('updateJson=' + endpoint)


if __name__ == "__main__":
    unittest.main()
