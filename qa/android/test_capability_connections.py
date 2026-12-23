"""Exercise Android server setup using the instrumentation APK's local fixtures."""
import pytest

from qa.android.capability_support import grouped_instrumentation


GROUP_TIMEOUT = 180
GROUPS = {
    "servers": {"NetworkEngineDialogTest": [
        "serverDialogGroupsEnginesOfOneServer", "uciPickerListsOnlyFilesThatSelectAnEngine",
        "deletingAServerRemovesItsEngines",
    ]},
    "connection": {"ConnectionTestTest": [
        "workingServerAfterPairing", "loginWithoutTlsAsksToPairAgain", "rejectedTokenAsksToPairAgain", "stoppedServerCanBeTestedAgain",
        "certificateIsConfirmedBeforeTheTokenIsSent", "firstCertificateIsShownBeforeTheTest",
    ]},
    "recovery": {"ConnectionTestTest": [
        "idleDisconnectDuringBookLookupRecoversTheWaitingTurn",
        "importedConnectionIsTestedThenUsed", "pairedEngineIsNotUsedUnlessChosen",
        "repeatedFailureKeepsItsMessage", "failedGameLeadsToTheTestAndResumes",
        "interruptedTurnResumesFromSamePosition", "disconnectWhileThinkingKeepsPlayersMove",
        "interruptedTurnCanBeResumedAfterLastRetry", "refusalDuringRetryKeepsSpecificAdvice",
        "changingModeCancelsThePendingRetry", "forceMoveOnceUntilReplyAcrossRotation",
        "forceMoveWaitsForPonderHit",
        "replacingForcedSearchIgnoresItsReply", "droppedForcedSearchReturnsToNormalPlay",
    ]},
    "silence": {"ConnectionTestTest": [
        "silentSocketChecksBeforeRetrying", "latePongRestoresSameSearch",
        "promptPongKeepsThinking", "leavingAnalysisClearsConnectionCheck",
    ]},
    "probes": {"ConnectionTestTest": [
        "fastReplyRequestsOneMoveWithoutChangingTheClock",
        "fastReplyStartsAtPonderHitAndAllowsAnEarlyMove",
        "fastReplyCannotStopAReplacementOrdinaryGame",
        "forceMoveKeepsCheckUntilContact", "promptAndLateReadyokKeepSameSearch",
        "unansweredProbeSurvivesRotationAndRetries",
    ]},
    "pairing": {"PairByCodeTest": [
        "codeLeadsFromTheBoardToAnEngineThatPlays", "wrongCodeCanBeCorrected", "codeNeedsSixDigits",
        "serverWithoutACodeSaysSo", "serverIsFoundOnTheNetwork", "noServerOnTheNetworkAsksForTheAddress",
        "serverChangesPortDuringDiscovery", "restartKeepsServiceName",
        "retiredPortOffersManualPairing",
        "cancellingDiscoveryIgnoresLaterAnnouncements", "closingSettingsStopsPairing",
    ]},
}


@pytest.mark.timeout(len(GROUPS) * GROUP_TIMEOUT + 60)
def test_server_setup_and_connection_recovery():
    grouped_instrumentation("android-connections", GROUPS, timeout=GROUP_TIMEOUT)
