"""Build a smaller ARM64 edition from a verified My iCSee home preview.

Use the same debug keystore as the universal build. Set MYICSEE_SIGN_PASS
in the environment for both passwords. Only use trusted local builds.
"""
import argparse
import os
import re
import shutil
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZipFile, ZipInfo

from check_home_update import ABIS, digest, inspect, metadata, require


def verify_variant(full, arm64):
    require(metadata(full) == metadata(arm64), "Mismatched version, signer or permissions")
    with ZipFile(full) as src, ZipFile(arm64) as dst:
        expected = {p for p in src.namelist() if not p.startswith("lib/armeabi-v7a/")}
        require(expected == set(dst.namelist()) and len(expected) == len(dst.infolist()),
                "Unexpected contents in ARM64 build")
        for name in sorted(expected):
            require(src.getinfo(name).compress_type == dst.getinfo(name).compress_type,
                    f"Changed compression method for {name}")
            require(digest(src, name) == digest(dst, name), f"Payload changed in {name}")
        print("Verified", len(expected), "entries including all ARM64 libraries, resources and DEX")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("universal", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--keystore", type=Path, required=True)
    args = parser.parse_args()
    require(not args.out.exists(), "Use a fresh output name")
    require(bool(os.getenv("MYICSEE_SIGN_PASS")), "Missing MYICSEE_SIGN_PASS")
    metadata(args.universal)
    libs = inspect(args.universal, True)
    require({n.split("/")[1] for n in libs} == ABIS, "Expected two ARM ABIs")
    require({n.split("/")[-1] for n in libs if n.startswith("lib/arm64-v8a/")} ==
            {n.split("/")[-1] for n in libs if n.startswith("lib/armeabi-v7a/")},
            "The two architectures differ in supported libraries")
    with tempfile.TemporaryDirectory() as work:
        raw, aligned, signed = (Path(work) / f"{n}.apk" for n in ("raw", "aligned", "signed"))
        with ZipFile(args.universal) as src, ZipFile(raw, "x") as dst:
            for entry in src.infolist():
                name = entry.filename
                if name.startswith("lib/armeabi-v7a/"):
                    continue
                require(not re.fullmatch(r"META-INF/[^/]+\.(?:SF|DSA|RSA|EC|MF)", name, re.I),
                        "Only APKs without a v1 signature are supported")
                info = ZipInfo(name, entry.date_time)
                info.compress_type = entry.compress_type
                info.external_attr = entry.external_attr
                info.create_system = entry.create_system
                with src.open(entry) as before, dst.open(info, "w") as after:
                    shutil.copyfileobj(before, after, 1024 * 1024)
        subprocess.run(["zipalign", "-P", "16", "4", raw, aligned], check=True)
        subprocess.run([
            "apksigner", "sign", "--ks", args.keystore, "--ks-key-alias", "androiddebugkey",
            "--ks-pass", "env:MYICSEE_SIGN_PASS", "--key-pass", "env:MYICSEE_SIGN_PASS",
            "--v1-signing-enabled", "false", "--v2-signing-enabled", "true",
            "--v3-signing-enabled", "false", "--v4-signing-enabled", "false",
            "--out", signed, aligned,
        ], check=True)
        verify_variant(args.universal, signed)
        with signed.open("rb") as src, args.out.open("xb") as dst:
            shutil.copyfileobj(src, dst)
        print(args.out.name, args.out.stat().st_size, "bytes")


if __name__ == "__main__":
    main()
