"""Check Android evidence without a device, including subprocess failures."""
import json
import re
import subprocess
from types import SimpleNamespace

import pytest

from qa import run
from qa.android import capability_support as support
from qa.android import test_capability_configuration as configuration
from qa.android import test_capability_connections as connections
from qa.android import test_capability_reliability as reliability
from qa.android import test_capability_talkback as talkback
from qa.android import test_capability_ui as ui


SERIAL = "emulator-1234"
CLASS = "org.petero.droidfish.Demo"
GROUPS = {"first": {"Demo": ["left"]}, "second": {"Demo": ["right"]}}


def status(method, code=0):
    return (f"INSTRUMENTATION_STATUS: class={CLASS}\n"
            f"INSTRUMENTATION_STATUS: test={method}\n"
            f"INSTRUMENTATION_STATUS_CODE: {code}\n")


def result(raw):
    return SimpleNamespace(returncode=0, stdout=raw, stderr="")


@pytest.mark.parametrize(("api", "grant", "manage"), [
    (21, False, False), (26, True, False), (29, True, False), (30, True, True),
])
def test_install_uses_supported_storage_permissions(tmp_path, monkeypatch, api, grant, manage):
    output = tmp_path / "droidfish/DroidFishApp/build/outputs/apk"
    for name in ("debug/DroidFishApp-debug.apk", "androidTest/debug/DroidFishApp-debug-androidTest.apk"):
        apk = output / name
        apk.parent.mkdir(parents=True)
        apk.touch()
    calls = []

    def adb(*args, **kwargs):
        calls.append(args)
        if args == ("shell", "getprop", "ro.build.version.sdk"):
            return result(str(api))
        return result("Success")

    monkeypatch.setattr(support, "ROOT", tmp_path)
    monkeypatch.setattr(support, "adb", adb)
    support.install()
    installs = [args for args in calls if args[0] == "install"]
    assert len(installs) == 2 and all(("-g" in args) == grant for args in installs)
    storage = ("shell", "appops", "set", support.PACKAGE, "MANAGE_EXTERNAL_STORAGE", "allow")
    assert (storage in calls) == manage


def test_install_refuses_focused_system_error_before_changing_device(monkeypatch):
    def adb(*args, **kwargs):
        assert args == ("shell", "dumpsys", "window")
        return result("  mCurrentFocus=Window{58ac2a2 u0 Application Not Responding: com.android.systemui}\n")

    monkeypatch.setattr(support, "adb", adb)
    with pytest.raises(AssertionError, match="not responding"):
        support.install()


def test_library_backup_has_its_own_device_deadline():
    assert set(ui.GROUPS["library"]) == {"GameLibraryTest"}
    assert set(ui.GROUPS["backup"]) == {"LibraryBackupTest"}
    assert ui.GROUP_TIMEOUT == 120


@pytest.fixture
def device(tmp_path, monkeypatch):
    apk = tmp_path / "app.apk"
    apk.write_bytes(b"initial")
    monkeypatch.setattr(support, "ROOT", tmp_path)
    monkeypatch.setenv("QA_RESULTS", str(tmp_path))
    monkeypatch.setenv("QA_ANDROID_SERIAL", SERIAL)
    calls, responses = [], [result(status("left") + "OK (1 test)\n")]

    def adb(*args, **options):
        if args[:3] == ("shell", "am", "instrument"):
            calls.append((args[args.index("class") + 1], options["timeout"]))
            response = responses.pop(0)
            if isinstance(response, Exception):
                raise response
            return response
        return result(b"")

    monkeypatch.setattr(support, "adb", adb)
    monkeypatch.setattr(support, "install", lambda: [apk])
    return SimpleNamespace(apk=apk, calls=calls, responses=responses,
                           receipt=lambda: json.loads((tmp_path / "example.receipt.json").read_text()))


def test_grouped_results_keep_case_names_and_apk_identity(device, tmp_path):
    device.responses.append(result(status("right") + "OK (1 test)\n"))
    receipt = support.grouped_instrumentation("example", GROUPS, timeout=15)
    assert device.calls == [(CLASS + "#left", 15), (CLASS + "#right", 15)]
    assert receipt == device.receipt()
    assert receipt["passed"] and receipt["serial"] == SERIAL and receipt["executed_tests"] == 2
    assert receipt["artifacts"] == {"app.apk": support.digest(device.apk)}
    assert [group["name"] for group in receipt["groups"]] == ["first", "second"]
    counts = run.junit_counts(tmp_path / "example.device.xml")
    assert counts["passed"] == 2
    wrapper = dict(status="passed", tests={"tests": 1}, child_tests=counts)
    run.verify_device_receipt(wrapper, tmp_path / "example.receipt.json", SERIAL, receipt["artifacts"])
    assert wrapper["status"] == "passed"


@pytest.mark.parametrize("raw", [
    "", "OK (0 tests)\n", status("right"), status("right") + "OK (2 tests)\n",
    status("right", -2) + "OK (1 test)\n", status("right", -3) + "OK (1 test)\n",
    status("wrong") + "OK (1 test)\n", status("right") * 2 + "OK (2 tests)\n",
])
def test_incomplete_or_wrong_second_group_cannot_pass(device, raw):
    device.responses.append(result(raw))
    with pytest.raises(AssertionError, match="second:"):
        support.grouped_instrumentation("example", GROUPS, timeout=15)
    receipt = device.receipt()
    assert not receipt["passed"] and receipt["groups"][0]["passed"]
    assert not receipt["groups"][1]["passed"] and len(device.calls) == 2


def test_deadline_preserves_partial_output_and_does_not_repeat(device, tmp_path):
    partial = (status("right", 1) + "waiting for dialog").encode()
    device.responses.append(subprocess.TimeoutExpired("adb", 15, output=partial))
    with pytest.raises(AssertionError, match="second: timed out after 15s"):
        support.grouped_instrumentation("example", GROUPS, timeout=15)
    receipt = device.receipt()
    assert not receipt["passed"] and receipt["executed_tests"] == 1
    assert "waiting for dialog" in (tmp_path / "example.instrumentation.txt").read_text()
    assert run.junit_counts(tmp_path / "example.device.xml")["tests"] == 1
    assert len(device.calls) == 2


def test_changed_apk_stops_before_the_next_group(device, monkeypatch):
    original = support.adb

    def change(*args, **kwargs):
        device.apk.write_bytes(b"changed")
        return original(*args, **kwargs)

    monkeypatch.setattr(support, "adb", change)
    with pytest.raises(AssertionError, match="APK files changed"):
        support.grouped_instrumentation("example", GROUPS, timeout=15)
    assert not device.receipt()["passed"] and len(device.calls) == 1


def test_overlapping_groups_rejected_before_install():
    with pytest.raises(AssertionError, match="duplicate"):
        support.grouped_instrumentation("example", {**GROUPS, "third": GROUPS["first"]}, timeout=15)


@pytest.mark.parametrize(("suite", "module", "methods"), [
    ("android-ui", ui, 106),
    ("android-connections", connections, 44),
    ("android-gameplay-configuration", configuration, 22),
    ("android-talkback", talkback, 8),
    ("android-reliability", reliability, 26),
])
def test_android_suite_coverage_and_deadlines(suite, module, methods):
    catalog = json.loads(run.CATALOG.read_text())
    selected = next(s for s in catalog["suites"] if s["id"] == suite)
    groups = module.GROUPS
    names = [(cls, method) for group in groups.values() for cls, cases in group.items() for method in cases]
    assert len(set(names)) == len(names) == methods
    # Explicit method filters must include new tests in the selected Java classes.
    source = run.ROOT / "droidfish/DroidFishApp/src/androidTest/java/org/petero/droidfish"
    for cls in {cls for cls, _ in names}:
        java = source.joinpath(*cls.split(".")).with_suffix(".java").read_text()
        declared = re.findall(r"@Test\s+public\s+void\s+(\w+)\s*\(", java)
        assert sorted(declared) == sorted(method for key, method in names if key == cls)
    test, = [value for key, value in vars(module).items() if key.startswith("test_")]
    timeout, = [mark.args[0] for mark in test.pytestmark if mark.name == "timeout"]
    assert module.GROUP_TIMEOUT * len(groups) < timeout < selected["timeout"]


@pytest.mark.parametrize(("change", "status"), [
    ("none", "passed"), ("missing", "failed"), ("invalid", "failed"), ("partial", "failed"),
    ("wrong-device", "failed"), ("wrong-count", "failed"), ("failed-case", "failed"),
    ("wrong-apk", "source_changed"), ("no-build", "failed"),
])
def test_runner_requires_matching_device_evidence(tmp_path, change, status):
    path = tmp_path / "receipt.json"
    result = dict(status="passed", reason="", child_tests={"tests": 1})
    expected = {"app.apk": "digest"}
    receipt = dict(serial=SERIAL, passed=True, executed_tests=1, cases=[{"code": 0}], artifacts=expected)
    if change == "no-build":
        expected = {}
    if change == "partial":
        receipt["passed"] = False
    if change == "wrong-device":
        receipt["serial"] = "emulator-0000"
    if change == "wrong-count":
        receipt["executed_tests"] = 2
    if change == "failed-case":
        receipt["cases"][0]["code"] = -2
    if change == "wrong-apk":
        receipt["artifacts"] = {"app.apk": "changed"}
    if change != "missing":
        path.write_text("{" if change == "invalid" else json.dumps(receipt))
    run.verify_device_receipt(result, path, SERIAL, expected)
    assert result["status"] == status


def test_runner_keeps_deadline_and_partial_group_reason(tmp_path):
    path = tmp_path / "receipt.json"
    path.write_text(json.dumps({"passed": False, "reason": "board: timed out after 10s"}))
    result = dict(status="timed_out", reason="suite deadline exceeded")
    run.verify_device_receipt(result, path, SERIAL, {"app.apk": "digest"})
    assert result["status"] == "timed_out"
    assert "suite deadline exceeded" in result["reason"] and "board: timed out" in result["reason"]


@pytest.mark.parametrize(("new_record", "passed"), [
    ("", True),
    ("12-22 12:59:13.632 1172 1172 I DEBUG : pid: 12, tid: 13, name: GC  >>> app.pawncraft <<<", False),
    ("12-22 12:59:13.632 1172 1172 I DEBUG : pid: 12, tid: 13, name: GC  >>> app.pawncraft.other <<<", True),
])
def test_api21_late_native_crash(tmp_path, monkeypatch, new_record, passed):
    from qa.android import run_instrumentation as runner

    old = "12-22 12:00:00.000 1172 1172 I DEBUG : pid: 12, tid: 13, name: GC  >>> app.pawncraft <<<\n"
    logs = iter([old, old + new_record])

    def execute(cmd, **kwargs):
        if "logcat" in cmd:
            assert "-d" in cmd and "-c" not in cmd
            return result(next(logs))
        if "getprop" in cmd:
            return result("21")
        if "install" in cmd:
            return result("Success")
        if "instrument" in cmd:
            return result(status("sample") + "OK (1 test)\nINSTRUMENTATION_CODE: -1\n")
        return result("package:android ok")

    monkeypatch.setattr(runner.subprocess, "run", execute)
    monkeypatch.setattr(runner.time, "sleep", lambda _: None)
    summary = runner.run(SERIAL, "app.apk", "test.apk", tmp_path)
    assert summary["ok"] is passed
    assert summary["completed"] and summary["tests"] == 1
    assert summary.get("native_crash", False) is not passed
    assert "pid:" not in (tmp_path / "summary.json").read_text()
