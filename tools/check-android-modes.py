#!/usr/bin/env python3
"""Check both debug APKs after running the Gradle or local SDK builds."""
import os
import subprocess
from pathlib import Path
from zipfile import ZipFile

sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
aapt = sdk / "build-tools/36.0.0/aapt2"
build = Path(__file__).resolve().parents[1] / "android/app/build"


def check(directory, *, tv_only):
    apk = directory / "outputs/apk/debug/app-debug.apk"
    if not apk.exists():
        apk = apk.with_name("app-debug-unsigned.apk")
    metadata = subprocess.check_output([aapt, "dump", "badging", apk], text=True)
    package = "eu.pulzargames.remote.tv" if tv_only else "eu.pulzargames.remote"
    launcher = "TvActivity" if tv_only else "MainActivity"

    def expect(name, actual, wanted=True):
        if actual != wanted:
            raise SystemExit(f"{apk} expected {name} to be {wanted}, got {actual}")

    expect(package, f"package: name='{package}'" in metadata)
    expect(launcher, f"launchable-activity: name='eu.pulzargames.remote.{launcher}'" in metadata)
    for permission in ["INTERNET", "CHANGE_WIFI_MULTICAST_STATE", "ACCESS_WIFI_STATE"]:
        expect(permission, "android.permission." + permission in metadata)
    for permission in ["CAMERA", "BLUETOOTH", "BLUETOOTH_CONNECT"]:
        expect(permission, f"android.permission.{permission}'" in metadata, not tv_only)

    with ZipFile(apk) as archive:
        dex = b"".join(archive.read(p) for p in archive.namelist() if p.endswith(".dex"))
    for name in ["TvClient", "TvPanel", "TvProtocol", launcher]:
        expect(name, f"Leu/pulzargames/remote/{name};".encode() in dex)
    for name in ["remote/MainActivity", "remote/Link", "remote/ScanActivity",
                 "remote/HardwarePad", "keyboard/PcKeyboardService"]:
        expect(name, f"Leu/pulzargames/{name};".encode() in dex, not tv_only)
    expect("ZXing", b"Lcom/google/zxing/" in dex, not tv_only)
    expect("TV-only launcher", b"Leu/pulzargames/remote/TvActivity;" in dex, tv_only)
    print(f"Verified {package} launcher, permissions and packaged classes")


check(build, tv_only=False)
check(build / "tv", tv_only=True)
