import importlib.util
import unittest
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
        manifest = BUILD.release_manifest("v0.3.0", zip_url, "Features and fixes", content)
        self.assertEqual(set(manifest), {"version", "versionCode", "zipUrl", "changelog", "sha256"})
        self.assertEqual(manifest["versionCode"], 3000)
        self.assertEqual(manifest["sha256"], BUILD.hashlib.sha256(content).hexdigest())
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
        result = BUILD.release_manifest('v0.3.1', 'https://github.com/alice/xhs-kernelsu-data-probe/releases/download/v0.3.1/xhs-kernelsu-data-probe-v0.3.1.zip', 'Fixes', b'zip')
        self.assertEqual(result['versionCode'], 3001)
        self.assertIn('github.com/alice/xhs-kernelsu-data-probe/releases/latest/download/update.json',
                      BUILD.render_module_prop((BUILD.MODULE / 'module.prop').read_text(encoding='utf-8'), 'v0.3.1', 'https://github.com/alice/xhs-kernelsu-data-probe/releases/latest/download/update.json'))

    def test_invalid_owner_and_repository_are_rejected(self):
        for value in ('owner/repo/extra','../repo','owner/../repo','owner;whoami/repo','owner/.','owner/..','owner/repo.'):
            with self.subTest(value=value), self.assertRaises(SystemExit):
                BUILD.build('v0.3.1', value)


if __name__ == "__main__":
    unittest.main()
