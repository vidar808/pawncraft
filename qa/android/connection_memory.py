"""Compare the failing window of #109 with its original order on fresh API 21 emulators."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import subprocess

from capability_support import APK_PATHS, device_cases, digest
from run_instrumentation import run

PACKAGE = "org.petero.droidfish."
CONNECTION = PACKAGE + "ConnectionTestTest"
PREFIX = ["net.margaritov.preference.colorpicker.AHSVColorTest",
          PACKAGE + "BoardAccessibilityTest", PACKAGE + "BoardAnimationTest",
          PACKAGE + "BoardNavigationTest", PACKAGE + "BookChooserTest", CONNECTION]
WINDOW = [CONNECTION + "#" + method for method in (
    "interruptedTurnResumesFromSamePosition", "pairedEngineIsNotUsedUnlessChosen",
    "fastReplyRequestsOneMoveWithoutChangingTheClock", "certificateIsConfirmedBeforeTheTokenIsSent")]
# SHA-256 of the first 64 class#method names joined by LF, no trailing LF.
# API 21 job 160011748090, artifact 17839752761, commit 9645335.
ORDER = "f51dd8ca0cd9bf780f36cc2f2288c4dfe7bec96b77afeba0d0b598fc558fed2f"
SERIAL = "emulator-5554"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("selection", choices=["isolated", "prefix"])
    isolated = parser.parse_args().selection == "isolated"
    packages = subprocess.check_output(["adb", "-s", SERIAL, "shell", "pm", "list", "packages"],
                                       text=True, timeout=30).splitlines()
    paths = {}
    for package, filename in APK_PATHS.items():
        if "package:" + package in packages:
            raise RuntimeError(f"{package} is already installed")
        paths[package], = Path("apks").rglob(Path(filename).name)
    out = Path("results")
    out.mkdir()
    hashes = {name: digest(path) for name, path in paths.items()}
    (out / "apks.json").write_text(json.dumps(hashes, indent=2) + "\n")
    args = ["listener=" + PACKAGE + "HeapListener"]
    if not isolated:
        # AndroidJUnitRunner 1.5.2 puts explicit classes in a HashSet. Filter
        # normal discovery instead so the board tests precede connections.
        # adb shell joins its arguments before invoking the device shell.
        pattern = "^(?:" + "|".join(map(re.escape, PREFIX)) + ")#"
        args.append("tests_regex=" + shlex.quote(pattern))
    summary = run(SERIAL, paths["app.pawncraft"], paths["app.pawncraft.test"], out,
                  classes=",".join(WINDOW) if isolated else None, runner_args=args, timeout=1800)
    if not summary["ok"] or summary["api"] != 21 or summary["skipped"]:
        raise RuntimeError("Expected a complete API 21 pass without skips")
    raw = (out / "instrumentation.txt").read_text()
    cases = [c["classname"] + "#" + c["name"] for c in device_cases(raw)]
    samples = re.findall(r"^INSTRUMENTATION_STATUS: heapBytes=(\S+) (\d+)$", raw, re.M)
    print(f"{len(cases)} cases, {len(samples)} heap samples", flush=True)
    if [name for name, _ in samples] != cases:
        raise RuntimeError("Expected one heap sample at the start of each case")
    if isolated:
        if cases != WINDOW:
            raise RuntimeError("Expected just cases 57–60 in order")
    elif hashlib.sha256("\n".join(cases).encode()).hexdigest() != ORDER or cases[56:60] != WINDOW:
        raise RuntimeError("Expected the original 64 cases in order")


if __name__ == "__main__":
    main()
