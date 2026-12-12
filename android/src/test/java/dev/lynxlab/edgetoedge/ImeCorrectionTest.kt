package dev.lynxlab.edgetoedge

import dev.lynxlab.edgetoedge.ImeCorrection.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class ImeCorrectionTest {
    private val correction = ImeCorrection()

    private fun open(bottom: Int) {
        correction.recordFrame(0, 0f, 0f)
        correction.recordFrame(bottom, bottom.toFloat(), 1f)
        correction.endAnimation(bottom)
    }

    @Test
    fun pixelLateInsetSurvivesRepeatedLayoutUntilCompletion() {
        open(148)
        assertEquals(Action.KEEP, correction.settle(148, 148f, 148f))
        assertEquals(Action.ANIMATE, correction.settle(965, 965f, 148f))
        correction.finishFrame {}
        assertEquals(Action.KEEP, correction.settle(965, 965f, 420f))
        correction.complete()
        assertEquals(Action.APPLY, correction.settle(965, 965f, 965f))
    }

    @Test
    fun ordinaryOpeningAndLaterEmojiResizeAreImmediate() {
        open(965)
        assertEquals(Action.KEEP, correction.settle(965, 965f, 965f))
        correction.finishFrame {}
        assertEquals(Action.APPLY, correction.settle(1200, 1200f, 965f))
    }

    @Test
    fun backOrDetachDiscardsPendingTarget() {
        open(148)
        assertEquals(Action.ANIMATE, correction.settle(965, 965f, 148f))
        correction.reset()
        assertEquals(Action.APPLY, correction.settle(965, 965f, 420f))
        correction.beginAnimation(420f)
        assertEquals(420f, correction.recordFrame(965, 965f, 1f))
        assertEquals(210f, correction.recordFrame(482, 482f, 0.5f))
        assertEquals(0f, correction.recordFrame(0, 0f, 0f))
        correction.endAnimation(965)
        assertEquals(Action.KEEP, correction.settle(0, 0f, 0f))
    }

    @Test
    fun earlyBackIgnoresFullRootAndStartsFromVisibleHeight() {
        correction.recordFrame(0, 0f, 0f)
        correction.recordFrame(42, 42f, 42f / 965)
        correction.endAnimation(965)
        assertEquals(Action.KEEP, correction.settle(42, 42f, 42f))
        assertEquals(Action.KEEP, correction.settle(965, 965f, 42f))
        correction.beginAnimation(42f)
        assertEquals(42f, correction.recordFrame(965, 965f, 1f))
        assertEquals(21f, correction.recordFrame(482, 482f, 0.5f))
        assertEquals(0f, correction.recordFrame(0, 0f, 0f))
    }

    @Test
    fun repeatedReopenIgnoresZeroRootAndRestartsFromCurrentHeight() {
        correction.recordFrame(0, 0f, 0f)
        correction.recordFrame(556, 556f, 556f / 965)
        correction.endAnimation(965)
        assertEquals(Action.KEEP, correction.settle(0, 0f, 556f))
        correction.beginAnimation(556f)
        assertEquals(556f, correction.recordFrame(0, 0f, 0f))
        assertEquals(760.5f, correction.recordFrame(482, 482.5f, 0.5f))
        assertEquals(965f, correction.recordFrame(965, 965f, 1f))
    }

    @Test
    fun cancelledWithoutReplacementAcceptsRootOnNextFrame() {
        correction.recordFrame(42, 42f, 42f / 965)
        correction.endAnimation(965)
        correction.finishFrame {}
        assertEquals(Action.APPLY, correction.settle(0, 0f, 42f))
    }

    @Test
    fun firstRootSampleOnNextFrameCanStillCorrectOpening() {
        open(148)
        correction.finishFrame {
            assertEquals(Action.ANIMATE, correction.settle(965, 965f, 148f))
        }
    }
}
