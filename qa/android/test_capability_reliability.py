"""Focused replay of the pairing and storage groups affected by #44."""
import pytest

from qa.android import test_capability_connections as connections, test_capability_ui as ui
from qa.android.capability_support import grouped_instrumentation

GROUP_TIMEOUT = max(connections.GROUP_TIMEOUT, ui.GROUP_TIMEOUT)
GROUPS = {
    "pairing": connections.GROUPS["pairing"],
    "library": ui.GROUPS["library"],
    "backup": ui.GROUPS["backup"],
}


@pytest.mark.timeout(len(GROUPS) * GROUP_TIMEOUT + 60)
def test_pairing_library_and_backup():
    grouped_instrumentation("android-reliability", GROUPS, timeout=GROUP_TIMEOUT)
