"""Build a KernelSU module and an optional KernelSU Manager cloud-update manifest."""
import argparse
import hashlib
import json
import re
import stat
import zipfile
import lzma
from urllib.request import Request, urlopen
from pathlib import Path
from urllib.parse import urlsplit

MODULE = Path(__file__).resolve().parent
ROOT = MODULE.parent
APK = ROOT / "android-data-probe" / "xhs-data-probe.apk"
FILES = (
    "customize.sh", "action.sh", "probe.sh", "notes.sh", "reader.sh", "lan.sh", "skip_mount",
    "webroot/index.html", "webroot/style.css", "webroot/boot.js", "webroot/app.js", "webroot/model.js",
    "webroot/kernelsu.js", "webroot/APACHE-2.0.txt", "webroot/THIRD_PARTY_NOTICES.md",
    "reader/core.js", "reader/agent.js", "reader/java-bridge.js", "reader/FRIDA-LICENSE.txt",
)
RUNTIME_VERSION="17.15.3"
RUNTIME_SHA256="c93b3331974cf125ac861ff2294ee96bf9e167b70018c0fe718a8263a9c5175b"


def runtime_binary():
    path=MODULE / "vendor" / "frida-inject"
    if path.is_file() and hashlib.sha256(path.read_bytes()).hexdigest()==RUNTIME_SHA256:
        return path
    path.parent.mkdir(parents=True,exist_ok=True)
    name=f"frida-inject-{RUNTIME_VERSION}-android-arm64.xz"
    request=Request(f"https://github.com/frida/frida/releases/download/{RUNTIME_VERSION}/{name}",headers={"User-Agent":"xhs-direct-reader-build"})
    with urlopen(request,timeout=60) as response:
        binary=lzma.decompress(response.read())
    if hashlib.sha256(binary).hexdigest()!=RUNTIME_SHA256:
        raise SystemExit("Pinned Android reader runtime SHA256 mismatch")
    temporary=path.with_suffix(".tmp");temporary.write_bytes(binary);temporary.replace(path)
    return path


def version_code(version):
    match = re.fullmatch(r"v?(\d+)\.(\d+)\.(\d+)", version)
    if not match:
        raise ValueError("version must use semantic form vMAJOR.MINOR.PATCH")
    major, minor, patch = map(int, match.groups())
    if max(major, minor, patch) > 999:
        raise ValueError("each version component must be <= 999")
    return major * 1_000_000 + minor * 1_000 + patch


def _github_url(url):
    parts = urlsplit(url)
    if (parts.scheme != "https" or parts.hostname != "github.com"
            or parts.netloc != "github.com" or parts.query or parts.fragment):
        raise ValueError("URL must use HTTPS on github.com")
    path_parts = parts.path.split("/")
    if len(path_parts) < 3:
        raise ValueError("URL must identify a GitHub repository")
    validate_repository("/".join(path_parts[1:3]))
    return parts


def validate_repository(repository):
    if not isinstance(repository, str) or repository.count("/") != 1:
        raise ValueError("repository must have the form owner/repository")
    owner, name = repository.split("/", 1)
    if (not re.fullmatch(r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?", owner)
            or "--" in owner
            or not re.fullmatch(r"[A-Za-z0-9_.-]{1,100}", name)
            or name in (".", "..") or name.endswith(".")):
        raise ValueError("repository must use valid GitHub owner/repository names")


def release_manifest(version, url, changelog, archive_bytes):
    parts = _github_url(url)
    match = re.fullmatch(r"/([^/]+)/([^/]+)/releases/download/(v\d+\.\d+\.\d+)/([A-Za-z0-9_.-]+\.zip)", parts.path)
    if not match or match[3] != "v" + version.removeprefix("v"):
        raise ValueError("ZIP URL must identify a versioned GitHub release asset")
    changelog_parts = _github_url(changelog)
    expected_notes_path = f"/{match[1]}/{match[2]}/releases/download/{match[3]}/changelog.md"
    if changelog_parts.path != expected_notes_path:
        raise ValueError("changelog must point to changelog.md in the same GitHub release")
    return {
        "version": version,
        "versionCode": version_code(version),
        "zipUrl": url,
        "changelog": changelog,
        "sha256": hashlib.sha256(archive_bytes).hexdigest(),
    }


def render_module_prop(template, version, update_json_url=None):
    props = []
    for line in template.splitlines():
        if line.startswith(("version=", "versionCode=", "updateJson=")) or line.lstrip().startswith("# updateJson"):
            continue
        props.append(line)
    props.extend(("version=" + version, "versionCode=" + str(version_code(version))))
    if update_json_url:
        parts = _github_url(update_json_url)
        if not re.fullmatch(r"/[^/]+/[^/]+/releases/latest/download/update\.json", parts.path):
            raise ValueError("update JSON URL must be GitHub Releases latest/download/update.json")
        props.append("updateJson=" + update_json_url)
    return "\n".join(props).rstrip() + "\n"


def configured_repository(template):
    endpoint = next((line.split("=", 1)[1].strip() for line in template.splitlines() if line.startswith("updateJson=")), "")
    if not endpoint:
        return None
    parts = _github_url(endpoint)
    match = re.fullmatch(r"/([^/]+)/([^/]+)/releases/latest/download/update\.json", parts.path)
    if not match:
        raise ValueError("Configured update URL must point to this repository's latest update.json")
    return f"{match[1]}/{match[2]}"


def build(version=None, repository=None, changelog="本机数据诊断模块更新", no_update=False):
    template = (MODULE / "module.prop").read_text(encoding="utf-8")
    if no_update and repository:
        raise SystemExit("--no-update and --repository cannot be combined")
    if repository is None and not no_update:
        try:
            repository = configured_repository(template)
        except ValueError as error:
            raise SystemExit(str(error)) from error
    if repository:
        try:
            validate_repository(repository)
        except ValueError as error:
            raise SystemExit(str(error)) from error
    if not APK.is_file():
        raise SystemExit("Build android-data-probe/xhs-data-probe.apk first")
    if version is None:
        version = next((line.split('=', 1)[1] for line in template.splitlines() if line.startswith('version=')), '')
    tag = "v" + version.removeprefix("v")
    try:
        code = version_code(tag)
        update_json_url = f"https://github.com/{repository}/releases/latest/download/update.json" if repository else None
        module_prop = render_module_prop(template, tag, update_json_url).encode("utf-8")
    except ValueError as error:
        raise SystemExit(str(error)) from error
    with zipfile.ZipFile(APK) as apk:
        required = {"AndroidManifest.xml", "classes.dex"}
        if not required.issubset(apk.namelist()):
            raise SystemExit("Invalid diagnostic APK")
        dex = apk.read("classes.dex")
        for marker in (b"local/xhs/dataprobe/RootProbe;", b"local/xhs/dataprobe/Snapshot;",
                       b"local/xhs/dataprobe/ReportDiff;", b"local/xhs/dataprobe/NoteMonitor;",
                       b"local/xhs/dataprobe/InteractionCacheProbe;", b"local/xhs/dataprobe/KnownAccountLookup;",
                       b"local/xhs/dataprobe/ScanInventory;", b"local/xhs/dataprobe/ModuleInfo;", b"local/xhs/dataprobe/CloudUpdate;", b"local/xhs/dataprobe/ReportView;",
                       b"local/xhs/dataprobe/DirectIngest;", b"local/xhs/dataprobe/DirectState;",
                       b"local/xhs/dataprobe/LanConsole;", b"local/xhs/dataprobe/LanCrypto;",
                       b"local/xhs/dataprobe/LanReaderStartup;", b"local/xhs/dataprobe/DirectConfig;", b"kernelEnvironment"):
            if marker not in dex:
                raise SystemExit("Rebuild APK with the current diagnostic engine")

    runtime=runtime_binary()
    out = MODULE / "dist"
    out.mkdir(exist_ok=True)
    archive = out / f"xhs-kernelsu-data-probe-{tag}.zip"
    with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_DEFLATED) as target:
        info = zipfile.ZipInfo("module.prop")
        info.create_system = 3
        info.external_attr = (stat.S_IFREG | 0o644) << 16
        info.compress_type = zipfile.ZIP_DEFLATED
        target.writestr(info, module_prop)
        for name in FILES:
            data = (MODULE / name).read_bytes().replace(b"\r\n", b"\n")
            if data.startswith(b"\xef\xbb\xbf"):
                raise SystemExit("Module files must not contain a UTF-8 BOM")
            if name.endswith(".sh") and not data.startswith(b"#!/system/bin/sh\n"):
                raise SystemExit("Invalid Android shell header: " + name)
            info = zipfile.ZipInfo(name)
            info.create_system = 3
            info.external_attr = (stat.S_IFREG | (0o755 if name.endswith(".sh") else 0o644)) << 16
            info.compress_type = zipfile.ZIP_DEFLATED
            target.writestr(info, data)
        target.write(APK, "probe.apk")
        info=zipfile.ZipInfo("reader/frida-inject");info.create_system=3;info.external_attr=(stat.S_IFREG | 0o755)<<16;info.compress_type=zipfile.ZIP_DEFLATED
        target.writestr(info,runtime.read_bytes())
    with zipfile.ZipFile(archive) as result:
        expected = set(FILES) | {"module.prop", "probe.apk", "reader/frida-inject"}
        if set(result.namelist()) != expected or result.testzip() is not None:
            raise SystemExit("Module archive verification failed")
        if hashlib.sha256(result.read("probe.apk")).digest() != hashlib.sha256(APK.read_bytes()).digest():
            raise SystemExit("Packaged engine differs from built APK")
    archive_bytes = archive.read_bytes()
    digest = hashlib.sha256(archive_bytes).hexdigest()
    archive.with_suffix(".zip.sha256").write_text(digest + "  " + archive.name + "\n", encoding="ascii")
    manifest = None
    if repository:
        zip_url = f"https://github.com/{repository}/releases/download/{tag}/{archive.name}"
        notes_url = f"https://github.com/{repository}/releases/download/{tag}/changelog.md"
        manifest = release_manifest(tag, zip_url, notes_url, archive_bytes)
        notes = f"# {tag}\n\n{changelog.strip()}\n\n当前为本机数据诊断模块，尚未实现自动私信。\n"
        (out / "changelog.md").write_text(notes, encoding="utf-8")
        (out / "update.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"archive": str(archive), "bytes": archive.stat().st_size, "sha256": digest,
                      "version": tag, "versionCode": code, "updateJson": update_json_url,
                      "manifest": manifest}, ensure_ascii=False))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--version", help="Defaults to the version in module.prop")
    parser.add_argument("--repository", help="GitHub owner/repository; defaults to the configured update repository")
    parser.add_argument("--no-update", action="store_true", help="Explicitly build a sideload-only ZIP with no update endpoint")
    parser.add_argument("--changelog", default="本机数据诊断模块更新")
    args = parser.parse_args()
    build(args.version, args.repository, args.changelog, args.no_update)
