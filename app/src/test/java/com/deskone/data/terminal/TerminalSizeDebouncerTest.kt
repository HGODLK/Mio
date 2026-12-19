package com.deskone.data.terminal

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalSizeDebouncerTest {
    @Test
    fun defaultWindowIsEightyMilliseconds() {
        assertEquals(80L, TerminalConfig.SIZE_DEBOUNCE_MS)
        runTest {
            val calls = mutableListOf<Pair<Int, Int>>()
            val debouncer = TerminalSizeDebouncer(this) { rows, cols -> calls += rows to cols }
            debouncer.request(30, 100)
            advanceTimeBy(79)
            runCurrent()
            assertEquals(emptyList<Pair<Int, Int>>(), calls)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(listOf(30 to 100), calls)
        }
    }

    @Test
    fun rapidChangesOnlyNotifyLatestSize() {
        runTest {
            val calls = mutableListOf<Pair<Int, Int>>()
            val debouncer = TerminalSizeDebouncer(this, delayMs = 80) { rows, cols -> calls += rows to cols }
            debouncer.request(30, 100)
            advanceTimeBy(40)
            debouncer.request(35, 110)
            advanceTimeBy(40)
            debouncer.request(42, 132)
            advanceTimeBy(79)
            runCurrent()
            assertEquals(emptyList<Pair<Int, Int>>(), calls)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(listOf(42 to 132), calls)
            assertEquals(42 to 132, debouncer.sentSize())
            assertNull(debouncer.pendingSize())
        }
    }

    @Test
    fun sameAsInitialOrAlreadySentIsIgnored() {
        runTest {
            val calls = mutableListOf<Pair<Int, Int>>()
            val debouncer = TerminalSizeDebouncer(this, initial = 24 to 80) { rows, cols -> calls += rows to cols }
            debouncer.request(24, 80)
            advanceTimeBy(200)
            runCurrent()
            assertEquals(emptyList<Pair<Int, Int>>(), calls)

            debouncer.request(30, 100)
            advanceTimeBy(80)
            runCurrent()
            assertEquals(listOf(30 to 100), calls)
            debouncer.request(30, 100)
            advanceTimeBy(200)
            runCurrent()
            assertEquals(listOf(30 to 100), calls)
        }
    }

    @Test
    fun returningToSentSizeCancelsPendingNotification() {
        runTest {
            val calls = mutableListOf<Pair<Int, Int>>()
            val debouncer = TerminalSizeDebouncer(this, initial = 24 to 80) { rows, cols -> calls += rows to cols }
            debouncer.request(30, 100)
            advanceTimeBy(40)
            debouncer.request(24, 80)
            advanceTimeBy(200)
            runCurrent()
            assertEquals(emptyList<Pair<Int, Int>>(), calls)
            assertNull(debouncer.pendingSize())
        }
    }

    @Test
    fun flushSendsPendingImmediatelyAndTimerDoesNotDuplicate() {
        runTest {
            val calls = mutableListOf<Pair<Int, Int>>()
            val debouncer = TerminalSizeDebouncer(this, delayMs = 80) { rows, cols -> calls += rows to cols }
            debouncer.request(36, 118)
            assertEquals(36 to 118, debouncer.pendingSize())
            debouncer.flush()
            assertEquals(listOf(36 to 118), calls)
            assertNull(debouncer.pendingSize())
            advanceTimeBy(200)
            runCurrent()
            assertEquals(listOf(36 to 118), calls)
            // 已无待定尺寸时 flush 是空操作
            debouncer.flush()
            assertEquals(listOf(36 to 118), calls)
        }
    }

    @Test
    fun cancelDropsPendingWithoutCallback() {
        runTest {
            val calls = mutableListOf<Pair<Int, Int>>()
            val debouncer = TerminalSizeDebouncer(this, delayMs = 80) { rows, cols -> calls += rows to cols }
            debouncer.request(40, 140)
            debouncer.cancel()
            advanceTimeBy(200)
            runCurrent()
            assertEquals(emptyList<Pair<Int, Int>>(), calls)
            assertNull(debouncer.pendingSize())
        }
    }

    @Test
    fun rowsAndColumnsAreClampedBeforeNotify() {
        runTest {
            val calls = mutableListOf<Pair<Int, Int>>()
            val debouncer = TerminalSizeDebouncer(this, delayMs = 80) { rows, cols -> calls += rows to cols }
            debouncer.request(0, 0)
            advanceTimeBy(80)
            runCurrent()
            assertEquals(listOf(TerminalConfig.MIN_ROWS to TerminalConfig.MIN_COLS), calls)
            debouncer.request(10000, 10000)
            advanceTimeBy(80)
            runCurrent()
            assertEquals(TerminalConfig.MAX_ROWS to TerminalConfig.MAX_COLS, calls.last())
        }
    }
}
