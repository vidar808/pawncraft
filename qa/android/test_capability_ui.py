import pytest

from qa.android.capability_support import grouped_instrumentation


GROUP_TIMEOUT = 120
GROUPS = {
    "board": {
        "view.ExplorationRestoreTest": ["fallbackRequiresFirstFrameAndWindowFocus"],
        "BoardAccessibilityTest": [
            "squaresSelectionLegalMovesAndFlip", "keyboardMovesFollowBothOrientations",
            "illegalMoveIsRejectedByController", "engineTurnHasNoMoveActions",
            "oneTouchAndPromotionUseExistingMoveFlow", "firstLayoutAndResizeExposeBoundsBeforeDraw",
            "captureAndMateAreAnnounced", "keyboardCursorAndSelectionSurviveBoardRebuild",
        ],
        "BoardNavigationTest": [
            "tabExitsAndReturnsToTheSameSquare", "selectionAndKeyboardMoveSurviveRebuildOnBothFlips",
            "hardwareMenuStillOpensAndClosesWithoutMoving", "immediateArrowAfterMenuNavigatesTheDrawerOnly",
            "switchingFromGameActionsToMenuReturnsToBlackClock", "bothClockMenusAcceptKeyboardAndReturnFocus",
            "menuInterruptsGameActionsBeforeFirstFrame",
            "editorPaletteAndMenuReturnToTheirStartingControls", "quickPlayAndModeCancelReturnToKeyboardTrigger",
            "rebuildDoesNotMoveControlFocusBackToBoard",
        ],
        "BoardAnimationTest": ["completedMoveHasNoStaleAnimationFrame"],
    },
    "library": {
        "GameLibraryTest": [
            "tabVisitsLibraryActionsAndLeavesTheGameList",
            "shortLibraryScrollsActionsWithoutLosingCancelOrGames",
            "filesAndStorageRespectLibraryAndKeepSearch",
            "searchFavoriteAndConfirmDeletion", "saveOpenAndClearHistoryIndependently",
            "byteLimitAndHeaderlessGameSurviveReopen", "failedCheckpointRefusesLibraryOpen",
            "rejectBadBatchAndOverflowWithoutEviction", "importAndExportSelectedGameThroughDocuments",
        ],
    },
    "backup": {
        "LibraryBackupTest": [
            "mergeKeepsExistingGamesAndBothSetsOfFavorites", "invalidOrInterruptedBackupRollsBackGamesAndStars",
            "fullLibraryRoundTripAndCapacityRollback", "filteredBackupAndConfirmedRestoreThroughDocuments",
            "pickerCancellationAndWrongFileKeepLibrary", "emptyLibraryAndPartialExportFailWithoutChangingSource",
        ],
    },
    "organization": {
        "LibraryOrganizationTest": [
            "upgradeKeepsOriginalGameIdBytesAndFavorite",
            "normalizeNamesEnforceLimitsAndKeepSharedMemberships",
            "restoreBothFormatsAndMergeDuplicateMemberships",
            "conflictsAndDamageRollBackNewGamesAndMemberships",
            "organizeCancelFilterAndResetOnBoard",
        ],
        "LibraryBulkTest": [
            "addRemoveAndUndoPersistWithoutChangingGames",
            "failedEditsRollBackAndStaleUndoCannotOverwriteChanges",
            "fullLibraryUndoIsLocalAndAConflictingMergeInvalidatesIt",
            "upgradeFromOrganizedLibraryPreservesMemberships",
            "exportSelectedInOrderWithHeadersAndRejectMissingIds",
            "filteredSelectionCancelEditAndUndoOnBoard",
            "selectedDocumentExportsOnlyMatchesAndProtectsExistingFile",
            "canceledPickerAndSelectionLeaveGamesUnchanged",
        ],
    },
    "statistics": {"LibraryStatsTest": [
        "declaredOpeningOverridesBookAndFallbackUsesMainLineOnly",
        "switchPlayerAndBreakdownWithinSearchPreservingBoardAndUndo",
        "respectFavoritesCollectionTagAndResultTogether",
        "unfinishedOnlyAndNoMatchesDoNotClaimZeroPercent",
        "drillIntoOverviewOpeningAndBlackWins",
        "reviewAnnotatedGameAndReturnThroughOpponentAndColor",
        "unavailableGameLeavesReportAndBoardIntact",
        "cancelWhileQueuedKeepsLibraryOpen",
    ]},
    "replay": {"LibraryStatsTest": [
        "replayBranchesCommentsAndReturnToFilteredReport",
        "replayNoMovesAndBlackToMoveFromCustomStart",
        "replayPanesReflowOnRepeatedResize", "jumpThroughNotesAndNestedAlternatives",
        "scrollWithoutMovingThenJumpToLateGameAndBack",
    ]},
    "checkpoints": {"GameHistoryTest": [
        "newGameRestoreCancelAndReturnToOutgoingBoard", "annotationAndDeletedBranchCanBeRecovered",
        "failedImportAndStaleRestoreDoNotReplaceTheBoard", "damagedCopyAndClearHistoryLeaveBoardAlone",
        "discardVariationsKeepsABeforeMoveCheckpoint",
    ]},
    "save-ownership": {"GameRecoveryTest": [
        "delayedFailureBelongsToPausedBoard", "overlappingBoardSuccessDoesNotEraseFailure",
        "recreatedBoardKeepsFailedSaveAcrossLayoutRebuild", "replacementInvalidatesBackgroundRetry",
        "landscapeWarningsLeaveBothHomeRanksPlayable", "portraitWarningsLeaveTurnAndToolbarReachable",
    ]},
    "history-recovery": {
        "MoveHistoryTest": [
            "browseAndActivateRepeatedMovesInDifferentBranches", "tabReturnsAndRebuildKeepsUnplayedCursor",
            "longScoreStaysAboveAnalysisAndEmptyGameHasNoTargets", "onlyRenderedMovesAreActionableAndOldActionsExpire",
            "blackStartAndNestedRepliesHaveTheirOwnMoveNumbers", "wrappedMoveOnlyRespondsOnItsGlyphs",
        ],
        "GameContinuityTest": ["editorRecreationKeepsInvalidDraftAndTool"],
        "GameRecoveryTest": [
            "pausedRestorePreservesExactElapsedTime", "laterReplySupersedesOnlyItsOwnSnapshot",
            "failedCommitRecoversReplyAndRetrySupersedesStaleCopy",
            "failedBothWritesAndCorruptCopyKeepPreviousGame", "warningOffersRetryOnTheLiveBoard",
            "missingOrTruncatedCacheFallsBackToLastGoodPause", "longAnnotatedBranchSurvivesUnavailableCache",
        ],
        "PgnRecoveryTest": [
            "canceledPickersDoNotChangeFileGameOrSaveHash", "wholeFilePickerExportsBothGamesAndKeepsDraft",
            "providerFailureOffersNewDestinationWithoutChangingGame",
            "failedLocalSaveReturnsToBoardWithCopyAction",
        ],
    },
    "editing": {"GameEditingTest": [
        "invalidAnnotationKeepsDraftAndSaveUpdatesOnlySelectedMove", "cancelBackAndChangedSelectionDiscardDraft",
        "bothBoardMenusCanReorderTheSameRepeatedMove", "deleteRequiresCurrentTargetAndPreservesOtherLines",
        "keyboardHeightChangesKeepAFieldAndBothActionsReachable",
        "startingPositionHasOneGameCommentAndNoMoveAnnotation", "accessibilityHoldOnAnotherMoveNamesBoardSelection",
        "shortcutEditsSelectionWhileKeyboardBrowsesAnotherLine", "nestedForkStillNamesTheEarlierBranch",
    ]},
    "headers": {"HeaderEditingTest": [
        "checkmateLocksOnlyTheScoreAtStartAndOnAnotherLine", "explainsWhiteMateStalemateAndInsufficientMaterial",
        "editableResultSurvivesExportAndKeepsTheSelectedVariation", "cancelBackAndChangedPositionDoNotApplyDrafts",
        "bothWinsCanBeSavedAndReopened", "labeledFieldsAndActionsFitAboveALandscapeKeyboard",
    ]},
    # This test can spend a minute waiting for engine analysis to settle.
    "mate": {"MateAnalysisDisplayTest": ["finalMateLineReachesTheScreen"]},
}


@pytest.mark.timeout(len(GROUPS) * GROUP_TIMEOUT + 60)
def test_board_accessibility_keyboard_animation_and_final_mate_line():
    grouped_instrumentation("android-ui", GROUPS, timeout=GROUP_TIMEOUT)
