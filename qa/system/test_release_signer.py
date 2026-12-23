"""Check release verifier policy without requiring a signing key or Android SDK."""
import hashlib
from pathlib import Path
import subprocess
import zipfile

import pytest

from qa import inspect_release as release


@pytest.fixture
def tools(tmp_path, monkeypatch):
    cert = tmp_path / "trusted.der"
    cert.write_bytes(b"independent signing identity")
    digest = hashlib.sha256(cert.read_bytes()).hexdigest()
    signers = {"arm.apk": [digest], "universal.apk": [digest]}
    calls = []
    monkeypatch.chdir(tmp_path)
    with zipfile.ZipFile("app.aab", "w") as bundle:
        bundle.writestr("META-INF/MANIFEST.MF", b"Manifest-Version: 1.0\r\n\r\n")
        bundle.writestr("BundleConfig.pb", b"fixture")

    def run(command, *, check, **kwargs):
        assert check
        calls.append(command)
        if command[0] == "apksigner":
            assert command[1] == "verify" and "--print-certs" in command
            output = "".join(f"Signer #{i} certificate SHA-256 digest: {value}\n"
                             for i, value in enumerate(signers[command[-1]], 1))
            return subprocess.CompletedProcess(command, 0, stdout=output)
        if command[0] == "keytool":
            assert "-importcert" in command
            assert command[command.index("-file") + 1] == str(cert)
            Path(command[command.index("-keystore") + 1]).touch()
        elif command[0] == "jarsigner":
            assert "-verify" in command and "-strict" in command
            assert Path(command[command.index("-keystore") + 1]).is_file()
            assert command[-2:] == ["app.aab", "release"]
        else:
            pytest.fail(f"Unexpected program {command[0]}")
        return subprocess.CompletedProcess(command, 0)

    monkeypatch.setattr(release, "apksigner", lambda: "apksigner")
    monkeypatch.setattr(release.subprocess, "run", run)
    return cert, signers, calls


def test_signed_outputs_require_an_independent_certificate():
    with pytest.raises(ValueError, match="signer-cert"):
        release.verify_signatures(["arm.apk"], "app.aab", None)


def test_all_apks_and_bundle_use_the_signing_identity(tools):
    cert, signers, calls = tools
    release.verify_signatures(list(signers), "app.aab", cert)
    assert [cmd[0] for cmd in calls] == ["apksigner", "apksigner", "keytool", "jarsigner"]
    store = Path(calls[-1][calls[-1].index("-keystore") + 1])
    assert not store.exists()


@pytest.mark.parametrize("identity", ["missing", "different", "extra"])
def test_reject_unexpected_apk_signers(tools, identity):
    cert, signers, calls = tools
    digest = signers["arm.apk"][0]
    signers["universal.apk"] = {
        "missing": [], "different": ["0" * 64], "extra": [digest, "0" * 64],
    }[identity]
    with pytest.raises(ValueError, match="universal.apk"):
        release.verify_signatures(list(signers), "app.aab", cert)
    assert [cmd[0] for cmd in calls] == ["apksigner", "apksigner"]


def test_signed_inspection_rejects_unsigned_bundle_without_manifest(tools):
    cert, signers, calls = tools
    with zipfile.ZipFile("app.aab", "w") as bundle:
        bundle.writestr("BundleConfig.pb", b"unsigned fixture")
    # The stub returns zero, as jarsigner -verify -strict can for this archive.
    with pytest.raises(ValueError, match="META-INF/MANIFEST.MF"):
        release.verify_signatures(list(signers), "app.aab", cert)
    assert [cmd[0] for cmd in calls] == ["apksigner", "apksigner"]


def test_failed_bundle_verification_stops_release_and_cleans_up(tools, monkeypatch):
    cert, signers, calls = tools
    run = release.subprocess.run

    def reject(command, **kwargs):
        result = run(command, **kwargs)
        if command[0] == "jarsigner":
            raise subprocess.CalledProcessError(4, command)
        return result

    monkeypatch.setattr(release.subprocess, "run", reject)
    with pytest.raises(subprocess.CalledProcessError) as error:
        release.verify_signatures(list(signers), "app.aab", cert)
    assert error.value.returncode == 4
    assert not Path(calls[-1][calls[-1].index("-keystore") + 1]).exists()


def test_release_workflow_checks_the_recorded_upload_certificate_before_signing():
    root = Path(__file__).resolve().parents[2]
    workflow = (root / ".github/workflows/release.yml").read_text()
    pin = (root / "qa/release-signer.sha256").read_text().split()
    assert len(pin) == 2 and len(bytes.fromhex(pin[0])) == 32 and pin[1] == "release.der"
    export = workflow.index('keytool -exportcert')
    verify = workflow.index('sha256sum --check "$GITHUB_WORKSPACE/qa/release-signer.sha256"')
    configure = workflow.index('echo "RELEASE_STORE_FILE=')
    assert export < verify < configure
