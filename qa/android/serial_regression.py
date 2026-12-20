"""Run the #44 regression on fresh emulators, one at a time, on the managed WSL host."""
import argparse
from contextlib import contextmanager
import fcntl
import json
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
import tempfile
import time
import uuid

from qa import run
from qa.android import emulators as emu

TARGETS = (("droidfish_test", 34, 4096), ("df_api36_16k", 36, 16384))
EVIDENCE = Path("/mnt/g/pwncraft/evidence")
MANAGED = Path("/mnt/pawncraft/managed")


def output(*cmd):
    return subprocess.check_output(cmd, text=True, timeout=30).strip()


def storage(label):
    subprocess.run(["pawncraft-scratch", "check", label, "--scratch-gib", "20",
                    "--local-gib", "2"], check=True)


def require_idle():
    devices = output(emu.ADB(), "devices").splitlines()
    if any(line.startswith("emulator-") for line in devices):
        raise RuntimeError("Another emulator is registered with adb. Leave it to its owner.")


def identify(target, name):
    key, api, page = target
    serial = emu.serial(key)

    def read(*args):
        result = emu.adb(serial, *args)
        result.check_returncode()
        return result.stdout.strip()

    if read("emu", "avd", "name").splitlines()[:1] != [name]:
        raise RuntimeError(f"Unexpected AVD on {serial}")
    if (read("shell", "getprop", "ro.build.version.sdk") != str(api)
            or read("shell", "getconf", "PAGESIZE") != str(page)):
        raise RuntimeError(f"Expected API {api} and {page}-byte pages")
    for setting in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        read("shell", "settings", "put", "global", setting, "0")
    read("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    read("shell", "wm", "dismiss-keyguard")
    read("shell", "settings", "put", "system", "screen_off_timeout", "2147483647")
    return dict(serial=serial, avd=name, api=api, page_bytes=page,
                fingerprint=read("shell", "getprop", "ro.build.fingerprint"))


@contextmanager
def device(target, directory, log):
    key, api, _ = target
    image, port = emu.MATRIX[key]
    name = f"pc{api}_{uuid.uuid4().hex[:12]}"
    env = dict(os.environ, TMPDIR=str(directory), TMP=str(directory), TEMP=str(directory))
    for var in ("ANDROID_AVD_HOME", "ANDROID_EMULATOR_HOME", "XDG_RUNTIME_DIR"):
        (directory / var).mkdir(mode=0o700)
        env[var] = str(directory / var)
    subprocess.run([emu.tool("avdmanager"), "create", "avd", "-n", name, "-k", image,
                    "-d", "pixel_5", "-c", "1024M"], input=b"no\n", check=True,
                   cwd=directory, env=env, stdout=log, stderr=subprocess.STDOUT, timeout=120)
    config = directory / "ANDROID_AVD_HOME" / f"{name}.avd/config.ini"
    lines = [line for line in config.read_text().splitlines()
             if not line.startswith(("disk.dataPartition.size=", "hw.ramSize="))]
    config.write_text("\n".join(lines + ["disk.dataPartition.size=3G", "hw.ramSize=3072", ""]))
    require_idle()
    proc = subprocess.Popen([emu.tool("emulator", "emulator"), "-avd", name, "-port", str(port),
                             "-no-window", "-no-audio", "-no-boot-anim", "-no-snapshot",
                             "-gpu", "swiftshader_indirect", "-cores", "4", "-memory", "3072",
                             "-no-metrics"], cwd=directory, env=env, stdout=log,
                            stderr=subprocess.STDOUT, start_new_session=True)
    try:
        deadline = time.monotonic() + 360
        while time.monotonic() < deadline:
            if proc.poll() is not None:
                raise RuntimeError(f"{name} exited at boot")
            if emu.ready(key):
                yield identify(target, name)
                return
            time.sleep(2)
        raise TimeoutError(f"{name} failed to boot")
    finally:
        run.terminate_group(proc)


def regression(source, ref, serial, destination):
    command = [sys.executable, "-B", "qa/run.py", "--profile", "android", "--strict",
               "--source-ref", ref, "--device", serial, "--output", str(destination),
               "--suite", "android-build", "--suite", "android-talkback", "--suite", "android-reliability"]
    proc = subprocess.Popen(command, cwd=source, env=dict(os.environ, ANDROID_SERIAL=serial),
                            start_new_session=True)
    try:
        if proc.wait():
            raise RuntimeError(f"Failed regression on {serial}, see {destination}")
    finally:
        if proc.poll() is None:
            # qa/run.py owns separate suite process groups. Let its finally blocks run.
            proc.send_signal(signal.SIGINT)
            try:
                proc.wait(timeout=30)
            except subprocess.TimeoutExpired:
                run.terminate_group(proc)


def matrix(ref, common, root, results, label):
    source = root / "source"
    subprocess.run(["git", "clone", "--quiet", "--shared", "--no-checkout", "--config",
                    f"lfs.storage={common / 'lfs'}", str(common), str(source)], check=True)
    subprocess.run(["git", "checkout", "--quiet", "--detach", ref], cwd=source, check=True)
    for index, target in enumerate(TARGETS):
        if index:
            storage(label)
        key = target[0]
        print(f"Starting {key}", flush=True)
        with tempfile.TemporaryDirectory(dir=root) as avd, (results / f"{key}.log").open("w") as log:
            with device(target, Path(avd), log) as info:
                (results / f"{key}.json").write_text(json.dumps(info, indent=2) + "\n")
                regression(source, ref, info["serial"], results / key)
                subprocess.run(["du", "-shx", "--", avd, str(source)], check=True)
        require_idle()


def execute(ref, common, scratch):
    label = "serial-" + uuid.uuid4().hex[:16]
    results = EVIDENCE / label
    try:
        storage(label)
        require_idle()
        results.mkdir()
        print(f"Evidence {results}", flush=True)
        status = dict(source=ref, status="failed")
        try:
            with tempfile.TemporaryDirectory(dir=scratch) as root:
                matrix(ref, common, Path(root), results, label)
            status["status"] = "passed"
        except KeyboardInterrupt:
            status["status"] = "interrupted"
            raise
        finally:
            (results / "summary.json").write_text(json.dumps(status, indent=2) + "\n")
            subprocess.run(["du", "-shx", "--", str(results)], check=True)
    finally:
        subprocess.run(["pawncraft-scratch", "finish", label], check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-ref", required=True, help="full commit ID of this checkout")
    ref = parser.parse_args().source_ref
    scratch = Path(os.environ.get("PAWNCRAFT_SCRATCH", "")).resolve()
    if scratch.parent != MANAGED or not re.fullmatch("[0-9a-f]{32}", scratch.name):
        parser.error("Use pawncraft-scratch run -- python3 -B -m qa.android.serial_regression")
    if (not re.fullmatch("[0-9a-f]{40}", ref) or output("git", "rev-parse", "HEAD") != ref
            or output("git", "status", "--porcelain", "--", "qa")):
        parser.error("Run from the pinned checkout with clean QA sources")
    common = Path(output("git", "rev-parse", "--path-format=absolute", "--git-common-dir"))
    fd = os.open(common, os.O_RDONLY | os.O_DIRECTORY)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        execute(ref, common, scratch)
    finally:
        os.close(fd)


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, signal.default_int_handler)
    main()
