"""Read-only release checks. Python 3.11+, no downloads or package execution.

python tools/verify-release.py
python tools/verify-release.py --packages PATH
python tools/verify-release.py --packages PATH --tv-packages TV_PATH --guide dist/Hostia-Guide.html --pages docs

PATH contains the published Hub 2.0.8 and Mac downloads, flat or in hub/ and
mac/ subdirectories. These include the original TV 0.9.5 APK and hub guide.
TV_PATH contains the separate TV 0.9.6 APK, .sha256 file and updated guide.
Use --pages to compare both releases with Pages and the unchanged hub feed.
APK verification requires Java and Android SDK build-tools 35.0.1, or an
explicit --build-tools directory.
"""
import argparse
import hashlib
import json
import os
import plistlib
import re
import subprocess
import sys
import tarfile
import tomllib
import zipfile
from pathlib import Path
from urllib.parse import urljoin
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
SIGNER = "81d9bae2d245d7b64f207168c5b720da032b383b1ec9a430f245fdf47308b013"
# The TV hotfix leaves the published hub and Mac packages byte-for-byte intact.
RETAINED_HUB = "2.0.8"
RETAINED_TV = ("local.hostia.tv", "0.9.5", "32")
RETAINED_APK_SHA256 = "505cb5d10be24feb833f42b1550bb7a2d90d455373b53a4370c290b259b789f4"
RETAINED_TV_GUIDE_SHA256 = "64fe5bfaa32ec50404ad89d4a9d1a777afeef1e427564d6cd2b66106aef70e8f"
RETAINED_GUIDE_SHA256 = "7788ec50fb5e388510597fdc6a9281e964d5c51b17901e502ab349cfda40bded"
HUB_SUMS_SHA256 = "790f0db60fbfde658f441b761de4b947fcd141a286087256bbc293060a925f75"
MAC_SUMS_SHA256 = "ecf690f9ab25874e34df36d965b7c2ae4398595186b50295a2e7899e0213e99a"
DOWNLOAD = "https://github.com/eddolo/hostia/releases/download/"
SITE = "https://eddolo.github.io/hostia/"


def check(ok, message):
    if not ok:
        raise ValueError(message)


def text(name):
    return (ROOT / name).read_text(encoding="utf-8")


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def review_digest(paths):
    # Match tools/guide.mjs, including its UTF-8 decoding of non-text assets.
    data = hashlib.sha256()
    for index, name in enumerate(sorted(paths)):
        if index:
            data.update(b"\0")
        content = (ROOT / name).read_bytes().decode("utf-8", "replace").replace("\r\n", "\n")
        data.update((name + "\0" + content).encode())
    return data.hexdigest()


def manifest(folder, package, version, previous):
    node = ElementTree.fromstring(text(folder + "/AndroidManifest.xml"))
    ns = "{http://schemas.android.com/apk/res/android}"
    code = int(node.attrib[ns + "versionCode"])
    check(node.attrib["package"] == package and node.attrib[ns + "versionName"] == version,
          f"{folder} manifest must specify {package} {version}")
    check(code > previous, f"{package} versionCode must exceed {previous}")
    return package, version, str(code)


def sources(v, tv):
    for prefix, name in [("", "hostia-hub"), ("desktop/", "hostia-desktop")]:
        package = tomllib.loads(text(prefix + "Cargo.toml"))["package"]
        lock = tomllib.loads(text(prefix + "Cargo.lock"))["package"]
        check(package["name"] == name and package["version"] == v, f"{name} Cargo.toml must specify {v}")
        check([p["version"] for p in lock if p["name"] == name] == [v], f"{name} Cargo.lock")
    conf = json.loads(text("desktop/tauri.conf.json"))
    check(conf["version"] == v and conf["identifier"] == "local.hostia.desktop", "Tauri version or identity")
    check(f'const dashboardVersion="{v}"' in text("web/app.tsx"), "Dashboard version")
    check(f"Hostia {v}" in text("android/Home.java"), "Android footer")
    check(re.search(r"(?m)^\s*image:\s*hostia-hub:" + re.escape(v) + r"\s*$", text("compose.yaml")), "Compose image")
    previous_tv = 31 if tv == RETAINED_TV[1] else 32
    ids = [manifest("android", "local.hostia.hub", v, 204),
           manifest("tv", "local.hostia.tv", tv, previous_tv)]
    if v == RETAINED_HUB:
        check(ids[0][2] == "208", "Android hub 2.0.8 must use versionCode 208")
    if tv == "0.9.6":
        check(ids[1][2] == "33", "TV preview 0.9.6 must use versionCode 33")
    if tv == RETAINED_TV[1]:
        check(ids[1] == RETAINED_TV, "Retained TV 0.9.5 must use versionCode 32")
    check(SIGNER in text("tools/MOBILE-BUILD.md"), "Android signing identity documentation")
    for name in ("README.md", "guide/content.html"):
        body = text(name)
        check(v in body and tv in body, f"Missing hub or TV version in {name}")
    review = json.loads(text("guide/review.json"))
    check(review["version"] == v, "Guide review version")
    paths = ["desktop/tauri.conf.json", "Cargo.toml", "desktop/Cargo.toml", "package.json",
             "package-lock.json", "Dockerfile", "compose.yaml", "tools/Hostia.cs", "tools/browser/browser.cjs",
             "tools/browser/package-lock.json", "tools/cross.sh", "hostia.service", "hostia-isolation.conf",
             "hostia-isolated.sh", *(p.name for p in ROOT.glob("*.cmd"))]
    for folder in ("web", "src", "desktop/src", "android", "tv", "cast-remote", "mac"):
        paths.extend(p.relative_to(ROOT).as_posix() for p in (ROOT / folder).rglob("*")
                     if p.is_file() and not (folder == "mac" and p.suffix == ".png"))
    for key, files in [("app", paths), ("guide", ["guide/content.html"]),
                       ("support", ["guide/guide.css", "guide/search.ts", "guide/offline.ts"])]:
        check(review[key] == review_digest(files), f"Stale review for {key}. Check guide/content.html and run npm run guide:review")
    return ids


def guide_check(data, v):
    page = data.decode("utf-8").replace("\r\n", "\n")
    check(f"<title>Hostia {v} " in page and text("guide/content.html") in page, "Offline guide version or body")
    check(text("guide/guide.css") in page and "<script>" in page, "Offline guide styles or search")
    check(not re.search(r"<(?:link|iframe|img|object|video|audio)\b|<script\b[^>]*\bsrc=", page, re.I),
          "External resource in offline guide")


def checksum(path, entries):
    values = {}
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        parts = line.split()
        check(len(parts) == 2 and re.fullmatch("[a-f0-9]{64}", parts[0]) and parts[1] not in values,
              f"Invalid or duplicate checksum in {path.name}")
        values[parts[1]] = parts[0]
    check(values.keys() == entries.keys(), f"{path.name} entries differ: {sorted(values.keys() ^ entries.keys())}")
    for name, expected in entries.items():
        check(values[name] == expected, f"Checksum mismatch for {name}")


def expected_tv_guide(path, current):
    # TV 0.9.5 shipped before the desktop-only Cast change. Pin both artifacts.
    if digest(path) == RETAINED_APK_SHA256:
        with zipfile.ZipFile(path) as z:
            original = z.read("assets/Hostia-Guide.html")
        check(hashlib.sha256(original).hexdigest() == RETAINED_TV_GUIDE_SHA256, "TV guide mismatch")
        return original
    return current


def android(path, tools, identity, guide, tv=False):
    if tv:
        check(path.stat().st_size <= 8388608, "TV APK exceeds updater limit")
        if identity == RETAINED_TV:
            check(digest(path) == RETAINED_APK_SHA256, "TV 0.9.5 must match the original signed APK")
    def output(*args):
        return subprocess.check_output(args, encoding="utf-8", errors="replace", timeout=90)
    signer = output("java", "-XX:-UsePerfData", "-jar", tools / "lib/apksigner.jar", "verify", "--print-certs", path)
    check(re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)", signer) == [SIGNER],
          f"Unexpected signing identity for {path.name}")
    badging = output(tools / ("aapt2.exe" if os.name == "nt" else "aapt2"), "dump", "badging", path)
    pkg = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging)
    check(pkg and pkg.group(1, 3, 2) == identity, f"Package or version mismatch for {path.name}")
    with zipfile.ZipFile(path) as z:
        embedded = z.read("assets/Hostia-Guide.html")
        if tv and identity == RETAINED_TV:
            check(hashlib.sha256(embedded).hexdigest() == RETAINED_TV_GUIDE_SHA256,
                  f"{path.name} must include the original TV guide")
        check(embedded == guide, f"{path.name} guide")
        check(z.getinfo("classes.dex").file_size > 0 and z.getinfo("assets/LICENSE").file_size > 0, path.name)
        library = "libconscrypt_jni.so" if tv else "libhostia.so"
        for abi in ["x86_64", "arm64-v8a", "armeabi-v7a"] + (["x86"] if tv else []):
            with z.open(f"lib/{abi}/{library}") as stream:
                check(stream.read(4) == b"\x7fELF", f"{path.name} {abi} library")


def archives(files, v, guide):
    prefix = f"Hostia-{v}/"
    with zipfile.ZipFile(files["windows"]) as z:
        check(z.testzip() is None and z.read(prefix + "Hostia-Guide.html") == guide, "Windows ZIP or guide")
        for name in ["Hostia.exe", "hostia-hub.exe", "hostia-desktop.exe", "TV-Browser/node.exe",
                     "TV-Browser/browser.cjs", "Cast-Remote/manifest.json", "LICENSE", "QR-NOTICES.txt",
                     "STORAGE-NOTICES.txt", *(p.name for p in ROOT.glob("*.cmd"))]:
            check(z.getinfo(prefix + name).file_size > 0, f"Windows ZIP missing {name}")
    with files["setup"].open("rb") as handle:
        check(handle.read(2) == b"MZ", "Windows Setup header")
    for key, arch, cpu in [("linux", "x86_64", 62), ("arm", "arm64", 183)]:
        prefix = f"Hostia-{v}-Linux-{arch}/"
        with tarfile.open(files[key], "r:gz") as tar:
            exe = tar.getmember(prefix + "hostia-hub")
            header = tar.extractfile(exe).read(20)
            check(exe.mode & 0o111 and header[:4] == b"\x7fELF" and int.from_bytes(header[18:20], "little") == cpu,
                  f"Linux {arch} executable")
            check(tar.extractfile(prefix + "Hostia-Guide.html").read() == guide, f"Linux {arch} guide")
            # Linux checkouts use LF. A standalone copy staged on Windows may use CRLF.
            compose = tar.extractfile(prefix + "compose.yaml").read().decode("utf-8").replace("\r\n", "\n")
            check(compose == text("compose.yaml"), f"Linux {arch} compose")
    check(files["compose"].read_text(encoding="utf-8") == text("compose.yaml"), "Compose file")
    with tarfile.open(files["docker"], "r:gz") as tar:
        records = json.load(tar.extractfile("manifest.json"))
        check(len(records) == 1 and f"hostia-hub:{v}" in records[0]["RepoTags"], "Docker image tag")
        config = json.load(tar.extractfile(records[0]["Config"]))
        check((config["os"], config["architecture"]) == ("linux", "amd64"), "Docker platform")
        for layer in records[0]["Layers"]:
            check(tar.getmember(layer).size, "Empty image layer")
    for key, cpu in [("apple", 0x100000C), ("intel", 0x1000007)]:
        with zipfile.ZipFile(files[key]) as z:
            base = "Hostia.app/Contents/"
            plist = plistlib.loads(z.read(base + "Info.plist"))
            check(plist["CFBundleIdentifier"] == "local.hostia.mac" and
                  plist["CFBundleVersion"] == plist["CFBundleShortVersionString"] == v, f"{key} Mac metadata")
            check(z.read(base + "Resources/Hostia-Guide.html") == guide, f"{key} Mac guide")
            for name in ["Hostia", "hostia-hub"]:
                with z.open(base + "MacOS/" + name) as handle:
                    header = handle.read(8)
                    check(header[:4] == b"\xcf\xfa\xed\xfe" and int.from_bytes(header[4:], "little") == cpu,
                          f"{key} Mac {name} CPU")


def layout(v, tv):
    hub = dict(setup=f"Hostia-{v}-Setup.exe", windows=f"Hostia-{v}-Windows.zip",
               linux=f"Hostia-{v}-Linux-x86_64.tar.gz", arm=f"Hostia-{v}-Linux-arm64.tar.gz",
               android=f"Hostia-{v}.apk", docker=f"Hostia-{v}-Docker-amd64.tar.gz", compose=f"compose-{v}.yaml")
    mac = dict(apple="Hostia-macOS-arm64.zip", intel="Hostia-macOS-x86_64.zip")
    extras = [f"Hostia-Guide-{v}.html", f"Hostia-{v}-Setup.sha256", f"Hostia-TV-{tv}.apk",
              f"Hostia-TV-{tv}.sha256", "Hostia-Cast-Remote.zip", "Hostia-Browser-Input.zip", "Hostia-Browser-Input-Guide.html"]
    return hub, mac, extras, f"Hostia-checksums-v{v.replace('.', '')}.txt"


def packages(directory, tools, ids, guide, v, tv, tv_packages=None):
    # TV has an independent rollout. Verify the original signed hub downloads
    # with their original guide and checksums, then verify the newer TV set.
    separate_tv = v == RETAINED_HUB and tv != RETAINED_TV[1]
    check(not tv_packages or separate_tv, "Use --packages alone for combined hub and TV releases")
    hub, mac, extras, sums = layout(v, RETAINED_TV[1] if separate_tv else tv)
    h, m = (directory / "hub", directory / "mac") if (directory / "hub").is_dir() else (directory, directory)
    paths = {name: h / name for name in [*hub.values(), *extras]}
    mac_guide = m / f"Hostia-Guide-{v}-Mac.html"
    mac_paths = {name: m / name for name in [*mac.values(), mac_guide.name]}
    for path in [*paths.values(), *mac_paths.values(), h / sums, m / "Hostia-macOS.sha256"]:
        check(path.is_file() and path.stat().st_size > 0, f"Missing or empty {path}")
    if separate_tv:
        check(digest(h / sums) == HUB_SUMS_SHA256, "Published hub checksum list changed")
        check(digest(m / "Hostia-macOS.sha256") == MAC_SUMS_SHA256, "Published Mac checksum list changed")
    hashes = {name: digest(path) for name, path in paths.items()}
    checksum(h / sums, hashes)
    checksum(m / "Hostia-macOS.sha256", {name: digest(p) for name, p in mac_paths.items()})
    checksum(h / extras[1], {hub["setup"]: hashes[hub["setup"]]})
    checksum(h / extras[3], {extras[2]: hashes[extras[2]]})
    standalone = (h / extras[0]).read_bytes()
    if separate_tv:
        check(hashes[extras[0]] == RETAINED_GUIDE_SHA256, "Original hub guide mismatch")
    else:
        guide_check(standalone, v)
        check(guide is None or standalone == guide, "Standalone guide mismatch")
    check(standalone == mac_guide.read_bytes(), "Mac guide mismatch")
    files = {k: h / n for k, n in hub.items()} | {k: m / n for k, n in mac.items()}
    archives(files, v, standalone)
    for name, prefix, folder in [(extras[4], "Cast-Remote", "cast-remote"), (extras[5], "Hostia-Browser-Input", "browser-input")]:
        with zipfile.ZipFile(h / name) as z:
            for part in ["manifest.json", "remote.js", "popup.html", "popup.js"]:
                check(z.read(prefix + "/" + part).decode().replace("\r\n", "\n") == text(folder + "/" + part),
                      f"Stale {name} {part}")
            if folder == "browser-input":
                check(z.read(prefix + "/Guide.html") == (h / extras[6]).read_bytes(), "Browser Input guide mismatch")
    android(files["android"], tools, ids[0], standalone)
    if separate_tv:
        android(h / extras[2], tools, RETAINED_TV, expected_tv_guide(h / extras[2], standalone), tv=True)
        if not tv_packages:
            return files, None
        tv_guide = (tv_packages / f"Hostia-TV-Guide-{tv}.html").read_bytes()
        guide_check(tv_guide, v)
        check(guide is None or tv_guide == guide, "TV standalone guide mismatch")
        apk = tv_packages / f"Hostia-TV-{tv}.apk"
        checksum(apk.with_suffix(".sha256"), {apk.name: digest(apk)})
        android(apk, tools, ids[1], tv_guide, tv=True)
        return files, digest(apk)
    android(h / extras[2], tools, ids[1], expected_tv_guide(h / extras[2], standalone), tv=True)
    return files, hashes[extras[2]]


def pages(directory, v, tv, files, tv_hash, identity, tools):
    hub, mac, extras, _ = layout(v, tv)
    feed = json.loads((directory / "updates.json").read_bytes())
    check(feed["schema"] == 1 and feed["hub"] == feed["mac"] == v, "Updater versions")
    check(set(feed["files"]) == set(hub) | set(mac), "Updater target list")
    for key, entry in feed["files"].items():
        check(0 < entry["bytes"] <= 128 * 1024**2 and re.fullmatch("[0-9a-f]{64}", entry["sha256"]), f"{key} metadata")
        if files:
            check(entry["bytes"] == files[key].stat().st_size and entry["sha256"] == digest(files[key]), f"{key} updater")
    media = digest(directory / "tv.apk")
    checksum(directory / "tv.sha256", {"tv.apk": media})
    check(not tv_hash or media == tv_hash, "Pages APK differs from release")
    offline = (directory / "Hostia-Guide.html").read_bytes()
    guide_check(offline, v)
    if not tv_hash:
        android(directory / "tv.apk", tools, identity, expected_tv_guide(directory / "tv.apk", offline), tv=True)
    else:
        with zipfile.ZipFile(directory / "tv.apk") as z:
            check(z.read("assets/Hostia-Guide.html") == expected_tv_guide(directory / "tv.apk", offline), "Offline and TV guides differ")
    guide = (directory / "guide.html").read_text(encoding="utf-8")
    check(DOWNLOAD + f"v{v}/" + extras[0] in links(guide, SITE), "Hosted guide download")
    check(f"<title>Hostia {v} " in guide and text("guide/content.html").split("</h1>", 1)[-1] in guide,
          "Hosted guide body differs from reviewed source")


def links(page, base):
    return {urljoin(base, x) for x in re.findall(r'href="([^"]+)"', page)}


def page_links(directory, v, tv):
    hub, mac, extras, sums = layout(v, tv)
    home = (directory / "index.html").read_text(encoding="utf-8")
    cinema = (directory / "tv/index.html").read_text(encoding="utf-8")
    hub_urls = {DOWNLOAD + f"v{v}/" + n for n in [*hub.values(), extras[0], extras[1], sums, extras[4], extras[5]]}
    mac_urls = {DOWNLOAD + f"v{v}-mac-preview/" + n for n in [*mac.values(), "Hostia-macOS.sha256", f"Hostia-Guide-{v}-Mac.html"]}
    main = links(home, SITE)
    check(hub_urls | mac_urls <= main, f"Missing direct links: {sorted((hub_urls | mac_urls) - main)}")
    for page, base in [(home, SITE), (cinema, SITE + "tv/")]:
        urls = links(page, base)
        check(f"https://github.com/eddolo/hostia/releases/tag/v{v}" in urls, f"Release tag link on {base}")
        if v == RETAINED_HUB and tv != RETAINED_TV[1]:
            check(f"https://github.com/eddolo/hostia/releases/tag/tv-v{tv}" in urls, f"TV release link on {base}")
        check({SITE + "tv.apk", SITE + "tv.sha256"} <= urls and f'download="{extras[2]}"' in page,
              f"TV links or download filename on {base}")
        stale = [u for u in urls if u.startswith(DOWNLOAD) and u not in hub_urls | mac_urls]
        check(not stale, f"Unexpected release links on {base}: {stale}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--version", default="2.0.8")
    parser.add_argument("--tv", default="0.9.6")
    parser.add_argument("--guide", type=Path, help="Optional build output to check against reviewed source and downloads")
    parser.add_argument("--packages", type=Path, help="Directory containing the downloaded or staged package set")
    parser.add_argument("--tv-packages", type=Path, help="Standalone TV release alongside the original 2.0.8 --packages")
    parser.add_argument("--pages", type=Path, help="Directory with final Pages files, e.g. docs")
    sdk = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT") or Path(os.getenv("LOCALAPPDATA", "")) / "Android/Sdk"
    parser.add_argument("--build-tools", type=Path, default=Path(sdk) / "build-tools/35.0.1")
    args = parser.parse_args()
    v, tv = args.version, args.tv
    check(all(re.fullmatch(r"\d+\.\d+\.\d+", s) for s in [v, tv]), "Use numeric release versions")
    ids = sources(v, tv)
    page_links(args.pages or ROOT / "docs", v, tv)
    print(f"Source versions, download links and guide review verified for hub {v}, TV {tv}")
    guide = args.guide.read_bytes() if args.guide else None
    if guide is not None:
        guide_check(guide, v)
        print("Compiled standalone guide checked")
    files, tv_hash = {}, None
    check(not args.tv_packages or args.packages, "--tv-packages needs --packages")
    if args.packages:
        files, tv_hash = packages(args.packages, args.build_tools, ids, guide, v, tv, args.tv_packages)
        print("Package contents, checksum lists and Android signatures checked")
        if not tv_hash:
            print(f"TV {tv} standalone release skipped. Supply --tv-packages to check its APK and guide.")
    else:
        print("Package and signing checks skipped")
    if args.pages:
        pages(args.pages, v, tv, files, tv_hash, ids[1], args.build_tools)
        print("Pages links, TV checksum and updater checked" + (" against packages" if files else " without package comparison"))
    else:
        print("Generated Pages assets and updater checks skipped")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, TypeError, zipfile.BadZipFile, tarfile.TarError, subprocess.SubprocessError) as exc:
        sys.exit(f"Release check failed: {exc}")
