"""Compare two trusted home preview APKs. Requires Android build-tools on PATH."""
import argparse
import hashlib
import io
import re
import struct
import subprocess
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile


MODEL = "assets/vision/efficientdet-lite0.tflite"
MODEL_SHA = "2e04c53bfeac0ac2a30c057c7e2a777594ce39baaac35a92f74fb1e8c4fc4e0b"
SDK = {"libFunSDK.so", "libfisheye.so", "libvrsoft.so"}
SDK_SHA = "d5588297f70afd973bc90c200e6f6eb5b05126fb6882893cdc9b6b561dc376f6"
ABIS = {"arm64-v8a", "armeabi-v7a"}
ENTRY_POINTS = {
    "com.lib.FunSDK", "com.manager.XMFunSDKManager",
    "com.manager.device.media.monitor.MonitorManager",
    "com.manager.device.media.playback.DevRecordManager",
    "org.tensorflow.lite.Interpreter", "androidx.media3.exoplayer.rtsp.RtspMediaSource",
    "myicsee.app.MainActivity", "myicsee.app.camera.CameraPreviewActivity",
    "myicsee.app.camera.SdkCameraActivity", "myicsee.app.camera.PhoneDetector",
    "myicsee.app.camera.CameraObservationService", "myicsee.app.camera.CameraWidget",
}


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def dex_classes(data):
    """Read declared class descriptors from the class_defs table, ignoring mere references."""
    def word(offset):
        return struct.unpack_from("<I", data, offset)[0]

    require(data.startswith(b"dex\n"), "Invalid DEX header")
    for index in range(word(96)):
        type_id = word(word(100) + index * 32)
        name_id = word(word(68) + type_id * 4)
        pos = word(word(60) + name_id * 4)
        while data[pos] >= 128:
            pos += 1
        start = pos + 1
        yield data[start:data.index(b"\0", start)]


def digest(archive, name):
    with archive.open(name) as stream:
        value = hashlib.sha256()
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
        return value.hexdigest()


def metadata(path):
    def run(*cmd):
        return subprocess.check_output([*cmd, str(path)], text=True)

    run("zipalign", "-c", "-P", "16", "4")
    sign = run("apksigner", "verify", "--print-certs")
    keys = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})$", sign, re.M)
    require(len(keys) == 1, "Expected one verified APK signer")
    info = run("aapt", "dump", "badging")
    version = re.search(r"^package: name='myicsee\.app\.preview\.home' versionCode='(\d+)'", info, re.M)
    require(version, "Unexpected application ID")
    permissions = {s for s in info.splitlines() if s.startswith("uses-permission")}
    require(permissions and "sdkVersion:'30'" in info, "Missing permissions or changed minSdk")
    return int(version[1]), keys[0], permissions


def sdk_classes(path):
    with path.open("rb") as stream:
        digest = hashlib.sha256()
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    require(digest.hexdigest() == SDK_SHA, "Unexpected FunSDK AAR")
    with ZipFile(path) as aar, ZipFile(io.BytesIO(aar.read("classes.jar"))) as jar:
        return {("L" + n[:-6] + ";").encode() for n in jar.namelist() if n.endswith(".class")}


def inspect(path, compact, vendor=None):
    with ZipFile(path) as apk:
        names = set(apk.namelist())
        require(len(names) == len(apk.infolist()), "Duplicate APK path")
        require(apk.testzip() is None, "Damaged APK")
        require(apk.getinfo(MODEL).compress_type == ZIP_STORED, "Model cannot be mapped")
        require(digest(apk, MODEL) == MODEL_SHA, "Unexpected detector model")
        native = {n: digest(apk, n) for n in names if n.startswith("lib/") and n.endswith(".so")}
        expected = {f"lib/{abi}/{lib}" for abi in ABIS for lib in SDK | {"libtensorflowlite_jni.so"}}
        require(expected <= native.keys(), "Missing SDK or CPU interpreter")
        dex = {n for n in names if re.fullmatch(r"classes\d*\.dex", n)}
        classes = set()
        for n in dex:
            for descriptor in dex_classes(apk.read(n)):
                require(descriptor not in classes, f"Duplicate class {descriptor!r}")
                classes.add(descriptor)
        for entry in ENTRY_POINTS:
            require(("L" + entry.replace(".", "/") + ";").encode() in classes, f"Missing {entry}")
        if vendor is not None:
            missing = vendor - classes
            require(not missing, f"Missing {len(missing)} FunSDK classes, e.g. {sorted(missing)[:3]}")
            print("FunSDK class definitions verified", len(vendor))
        if compact:
            for n in native.keys() | dex:
                require(apk.getinfo(n).compress_type == ZIP_DEFLATED, f"Not compressed: {n}")
        groups = {
            "FunSDK": {n for n in native if Path(n).name in SDK},
            "AI": {n for n in native if n.endswith("/libtensorflowlite_jni.so")} | {MODEL},
            "DEX": dex,
        }
        totals = {key: sum(apk.getinfo(n).compress_size for n in group) for key, group in groups.items()}
        totals["other"] = path.stat().st_size - sum(totals.values())
        print(path.name, path.stat().st_size, "bytes", totals, len(classes), "classes")
        return native


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("baseline", type=Path)
    parser.add_argument("candidate", type=Path)
    parser.add_argument("--sdk-aar", type=Path, help="Also compare every class in the pinned FunSDK AAR")
    args = parser.parse_args()
    before, after = metadata(args.baseline), metadata(args.candidate)
    require(before[0] < after[0], "Version code must increase")
    require(before[1] == after[1], "Different signing certificate")
    require(before[2] == after[2], "Permissions changed")
    vendor = sdk_classes(args.sdk_aar) if args.sdk_aar else None
    native = inspect(args.baseline, False, vendor)
    require(native == inspect(args.candidate, True, vendor), "Native payload changed")
    print("Matching signer, permissions, model and", len(native), "native files")
    print(f"Download reduction: {1 - args.candidate.stat().st_size / args.baseline.stat().st_size:.1%}")


if __name__ == "__main__":
    main()
