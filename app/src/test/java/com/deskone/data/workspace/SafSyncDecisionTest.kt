package com.deskone.data.workspace

import org.junit.Assert.assertEquals
import org.junit.Test

class SafSyncDecisionTest {
    private fun decide(
        source: Boolean, work: Boolean, sourceHash: String?, workHash: String?, base: String?, readOnly: Boolean = false,
    ) = SafSyncDecision.decide(source, work, sourceHash, workHash, base, readOnly)

    @Test fun firstImportPullsSourceOnlyFiles() {
        assertEquals(SafSyncAction.PULL, decide(true, false, "A", null, null))
        assertEquals(SafSyncAction.NONE, decide(false, false, null, null, "OLD"))
    }

    @Test fun workOnlyNewFileIsPushedButRespectsReadOnlySource() {
        assertEquals(SafSyncAction.PUSH, decide(false, true, null, "W", null))
        assertEquals(SafSyncAction.PUSH_BLOCKED_READ_ONLY, decide(false, true, null, "W", null, readOnly = true))
    }

    @Test fun oneSidedChangesSyncWhenOtherSideMatchesBase() {
        assertEquals(SafSyncAction.PULL, decide(true, true, "NEW", "BASE", "BASE"))
        assertEquals(SafSyncAction.PUSH, decide(true, true, "BASE", "NEW", "BASE"))
        assertEquals(SafSyncAction.PUSH_BLOCKED_READ_ONLY, decide(true, true, "BASE", "NEW", "BASE", readOnly = true))
        assertEquals(SafSyncAction.UPDATE_BASE, decide(true, true, "SAME", "SAME", "OLD"))
    }

    @Test fun bothSidesChangedOrUnknownBaseIsConflictNeverOverwrite() {
        assertEquals(SafSyncAction.CONFLICT, decide(true, true, "SOURCE_NEW", "WORK_NEW", "BASE"))
        assertEquals(SafSyncAction.CONFLICT, decide(true, true, "SOURCE", "WORK", null))
        assertEquals(SafSyncAction.CONFLICT, decide(true, false, "SOURCE", null, "BASE"))
        assertEquals(SafSyncAction.CONFLICT, decide(true, false, "SOURCE_NEW", null, "BASE"))
    }

    @Test fun externalDeletionOnlyDeletesUnmodifiedWorkCopy() {
        assertEquals(SafSyncAction.DELETE_WORK, decide(false, true, null, "BASE", "BASE"))
        assertEquals(SafSyncAction.CONFLICT, decide(false, true, null, "WORK_NEW", "BASE"))
    }

    @Test fun noCaseDeletesSourceFile() {
        val actions = listOf(
            decide(false, true, null, "BASE", "BASE"),
            decide(false, true, null, "NEW", "BASE"),
            decide(false, true, null, "W", null),
            decide(false, true, null, "W", null, true),
        )
        assertEquals(listOf(SafSyncAction.DELETE_WORK, SafSyncAction.CONFLICT, SafSyncAction.PUSH, SafSyncAction.PUSH_BLOCKED_READ_ONLY), actions)
    }
}
