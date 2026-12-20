"""Exercise the managed Android supervisor without creating real AVDs."""
import json
from pathlib import Path
import subprocess
from types import SimpleNamespace

import pytest

from qa.android import serial_regression as serial


@pytest.fixture
def host(tmp_path, monkeypatch):
    evidence = tmp_path / "evidence"
    evidence.mkdir()
    scratch = tmp_path / "scratch"
    scratch.mkdir()
    calls = []

    def command(args, **kwargs):
        calls.append(args)
        if args[0] == "avdmanager":
            name = args[args.index("-n") + 1]
            directory = Path(kwargs["env"]["ANDROID_AVD_HOME"]) / (name + ".avd")
            directory.mkdir()
            (directory / "config.ini").touch()

    monkeypatch.setattr(serial, "EVIDENCE", evidence)
    monkeypatch.setattr(serial.subprocess, "run", command)
    monkeypatch.setattr(serial, "output", lambda *args: "sha" if args[0] == "git" else "List of devices attached")
    monkeypatch.setattr(serial.emu, "tool", lambda *parts: parts[-1])
    return SimpleNamespace(evidence=evidence, scratch=scratch, calls=calls)


@pytest.mark.parametrize("reason", ["busy", "space"])
def test_preflight_never_starts_a_build_or_emulator(host, monkeypatch, reason):
    if reason == "busy":
        monkeypatch.setattr(serial, "output", lambda *args: "List of devices attached\nemulator-5580\toffline")
    else:
        def denied(label):
            raise RuntimeError("quota")
        monkeypatch.setattr(serial, "storage", denied)
    with pytest.raises(RuntimeError, match="quota|registered"):
        serial.execute("sha", Path("common"), host.scratch)
    assert not list(host.evidence.iterdir())
    assert not list(host.scratch.iterdir())
    assert [c[1] for c in host.calls] == (["check", "finish"] if reason == "busy" else ["finish"])


@pytest.mark.parametrize(("error", "status", "shutdown_error"), [
    (None, "passed", False), (RuntimeError, "failed", False), (KeyboardInterrupt, "interrupted", False),
    (None, "failed", True), (KeyboardInterrupt, "interrupted", True),
])
def test_dispose_before_next_target_and_keep_evidence(host, monkeypatch, error, status, shutdown_error):
    owned = []
    stopped = []
    visited = []

    def launch(args, **kwargs):
        assert not owned
        if stopped:
            assert not stopped[-1].exists()
        owned.append(kwargs["cwd"])
        return SimpleNamespace(poll=lambda: None)

    def suite(source, ref, device, destination):
        assert owned and owned[0].exists()
        visited.append(device)
        destination.mkdir()
        (destination / "log").write_text("retained")
        if error:
            raise error()

    monkeypatch.setattr(serial.subprocess, "Popen", launch)
    monkeypatch.setattr(serial.emu, "ready", lambda key: True)
    monkeypatch.setattr(serial, "identify", lambda t, name: dict(serial=serial.emu.serial(t[0])))

    def terminate(proc):
        stopped.append(owned.pop())
        if shutdown_error:
            raise TimeoutError("stop timed out")

    monkeypatch.setattr(serial.run, "terminate_group", terminate)
    monkeypatch.setattr(serial, "regression", suite)
    args = ("sha", Path("common"), host.scratch)
    if error or shutdown_error:
        with pytest.raises(error or TimeoutError):
            serial.execute(*args)
    else:
        serial.execute(*args)
    assert visited == (["emulator-5580"] if error or shutdown_error else ["emulator-5580", "emulator-5568"])
    assert len(stopped) == len(visited) and not owned
    assert not list(host.scratch.iterdir())
    result, = host.evidence.iterdir()
    summary = json.loads((result / "summary.json").read_text())
    assert summary["source"] == "sha" and summary["status"] == status
    assert summary["scratch"] == str(host.scratch)
    if shutdown_error and error:
        assert summary["notes"] == ["Emulator cleanup also failed: stop timed out"]
    assert (result / "droidfish_test/log").read_text() == "retained"
    assert host.calls[-1] == ["pawncraft-scratch", "finish", result.name]
    assert sum(c[1] == "check" for c in host.calls) == len(visited)


@pytest.mark.parametrize("identity", ["other", "wrong-page"])
def test_wrong_avd_or_page_size_is_rejected_before_settings_change(monkeypatch, identity):
    def read(serial_number, *args):
        assert "settings" not in args
        reply = {"name": "other" if identity == "other" else "owned", "ro.build.version.sdk": "36",
                 "PAGESIZE": "4096"}[args[-1]]
        return subprocess.CompletedProcess(args, 0, stdout=reply)
    monkeypatch.setattr(serial.emu, "adb", read)
    with pytest.raises(RuntimeError, match="Unexpected AVD|16384"):
        serial.identify(serial.TARGETS[1], "owned")


@pytest.mark.parametrize("mismatch", [None, "changed", "swapped"])
def test_compare_on_device_digests_with_build(host, monkeypatch, mismatch):
    artifacts = {serial.APK_PATHS["app.pawncraft"]: "app", serial.APK_PATHS["app.pawncraft.test"]: "test"}
    if mismatch == "swapped":
        artifacts = dict(zip(artifacts, ["test", "app"]))
    report = dict(suites=[dict(id="android-build", artifacts=artifacts)])
    (host.evidence / "report.json").write_text(json.dumps(report))

    def read(*args):
        if "pm" in args:
            return "package:/data/app/~~folder==/" + args[-1] + "-sample==/base.apk"
        if ".test-" in args[-1]:
            return "test  base.apk"
        return "changed  base.apk" if mismatch == "changed" else "app  base.apk"

    monkeypatch.setattr(serial, "output", read)
    if mismatch:
        with pytest.raises(RuntimeError, match="Installed APKs differ"):
            serial.verify_install("emulator-5580", host.evidence)
    else:
        serial.verify_install("emulator-5580", host.evidence)
    assert (host.evidence / "installed.json").is_file()


def test_unmanaged_storage_is_refused(monkeypatch, tmp_path):
    monkeypatch.setenv("PAWNCRAFT_SCRATCH", str(tmp_path))
    monkeypatch.setattr(serial.sys, "argv", ["serial", "--source-ref", "a" * 40])
    with pytest.raises(SystemExit) as stopped:
        serial.main()
    assert stopped.value.code == 2
