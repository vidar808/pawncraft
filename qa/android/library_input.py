"""Run one library navigation selection on a fresh API 36 / 16 KB CI emulator."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess

from capability_support import APK_PATHS, device_cases
from run_instrumentation import run


TAB = "switchPlayerAndBreakdownWithinSearchPreservingBoardAndUndo"
REPLAY = "replayBranchesCommentsAndReturnToFilteredReport"
CASES = {"tab": [TAB], "replay": [REPLAY], "pair": [TAB, REPLAY]}
CLASS = "org.petero.droidfish.LibraryStatsTest"


def adb(*args):
    return subprocess.check_output(["adb", "-s", "emulator-5554", "shell", *args],
                                   text=True, timeout=30).strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("selection", choices=CASES)
    args = parser.parse_args()
    expected = [f"{CLASS}#{name}" for name in CASES[args.selection]]
    out = Path("results")
    out.mkdir()
    if adb("getprop", "ro.build.version.sdk") != "36" or adb("getconf", "PAGESIZE") != "16384":
        raise RuntimeError("Expected Android 16 with 16 KB pages")
    packages = adb("pm", "list", "packages").splitlines()
    paths = {}
    for package, filename in APK_PATHS.items():
        if f"package:{package}" in packages:
            raise RuntimeError(f"{package} already installed before the first run")
        apk, = Path("apks").rglob(Path(filename).name)
        paths[package] = apk

    summary = run("emulator-5554", paths["app.pawncraft"], paths["app.pawncraft.test"],
                  out, classes=",".join(expected), timeout=300)
    installed = {}
    for package, apk in paths.items():
        path, = adb("pm", "path", package).splitlines()
        digest = adb("sha256sum", path.removeprefix("package:")).split()[0]
        with apk.open("rb") as source:
            if digest != hashlib.file_digest(source, "sha256").hexdigest():
                raise RuntimeError(f"Installed {package} differs from the build")
        installed[package] = digest
    (out / "installed.json").write_text(json.dumps(installed, indent=2) + "\n")
    raw = (out / "instrumentation.txt").read_text()
    actual = [f"{c['classname']}#{c['name']}" for c in device_cases(raw)]
    print("Executed", actual, flush=True)
    if actual != expected or not summary["ok"] or summary["skipped"]:
        raise RuntimeError(f"Expected one pass per selected method in order: {expected}")


if __name__ == "__main__":
    main()
