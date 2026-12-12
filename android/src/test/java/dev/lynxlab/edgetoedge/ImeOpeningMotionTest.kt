package dev.lynxlab.edgetoedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeOpeningMotionTest {
    private val density = 2.625f

    private fun ImeOpeningMotion.drawAt(now: Long): ImeOpeningMotion.Frame =
        requireNotNull(draw(now) { it / density })

    @Test
    fun severalCallbacksBeforeADrawSpendOneStep() {
        val motion = ImeOpeningMotion.opening(148, 965, 0, 0f)
        motion.recordFrame(0, 0f)
        motion.recordFrame(0, .1f)
        motion.recordFrame(148, .9f)
        assertEquals(50f, motion.drawAt(80).height)
        assertEquals(100f, motion.drawAt(88).height)
    }

    @Test
    fun closingStartsAtLastDrawnHeightWithEitherSystemExtent() {
        for (extent in listOf(148, 965)) {
            val motion = ImeOpeningMotion.handoff(extent, null, 0, 965, 160f)
            motion.recordFrame(extent, .1f)
            motion.recordFrame(extent / 2, .2f)
            assertEquals(160f, motion.drawAt(0).height)
            motion.recordFrame(extent / 3, .6f)
            assertEquals(110f, motion.drawAt(8).height)
            assertEquals(80f, motion.drawAt(16).height, .001f)
            motion.recordFrame(0, 1f)
            assertEquals(30f, motion.drawAt(24).height, .001f)
            assertEquals(0f, motion.drawAt(32).height)
        }
    }

    @Test
    fun reopeningUsesTheNewTargetAndStartsAtLastDrawnHeight() {
        val motion = ImeOpeningMotion.handoff(148, 965, 965, 965, 90f)
        motion.recordFrame(0, .2f)
        assertEquals(90f, motion.drawAt(0).height)
        motion.recordFrame(69, .6f)
        assertEquals(140f, motion.drawAt(8).height)
        assertTrue(motion.drawAt(16).needsAnotherFrame)
        motion.recordFrame(148, 1f)
        assertTrue(motion.end(300))
        assertFalse(motion.settle(148, 301, false))
        assertTrue(motion.settle(965, 302, true))
        assertFalse(motion.settle(965, 302, false))
        repeat(5) { motion.drawAt(308L + 8L * it) }
        assertEquals(965f / density, motion.drawAt(350).height)
        assertTrue(motion.drawAt(350).complete)
    }

    @Test
    fun reopeningDoesNotMoveDownTowardAShortInsetBeforeItSettles() {
        val close = ImeOpeningMotion.handoff(965, null, 0, 965, 160f)
        close.recordFrame(965, 0f)
        close.drawAt(0)
        close.recordFrame(483, .5f)
        val interruptedHeight = close.drawAt(8).height
        assertEquals(110f, interruptedHeight)

        val reopen = ImeOpeningMotion.handoff(148, null, 148, 148, interruptedHeight)
        reopen.recordFrame(0, 0f)
        assertEquals(interruptedHeight, reopen.drawAt(16).height)
        reopen.recordFrame(148, 1f)
        assertEquals(interruptedHeight, reopen.drawAt(280).height)
        assertFalse(reopen.end(300))
        assertFalse(reopen.settle(148, 300, true))
        assertTrue(reopen.settle(148, 308, false))
        assertEquals(60f, reopen.drawAt(308).height)
        assertEquals(148f / density, reopen.drawAt(316).height)
    }

    @Test
    fun staleInsetExpiresAndDuplicateLayoutsDoNotRestartReconciliation() {
        val motion = ImeOpeningMotion.opening(148, 965, 0, 965f / density)
        motion.recordFrame(148, 1f)
        assertTrue(motion.end(300))
        assertFalse(motion.settle(148, 379, false))
        assertNull(motion.draw(379) { it / density })
        assertTrue(motion.settle(148, 380, false))
        assertEquals(965f / density - 50f, motion.drawAt(380).height)
        assertFalse(motion.settle(148, 381, false))
        assertEquals(965f / density - 100f, motion.drawAt(388).height)
    }

    @Test
    fun anInterruptedOpeningDoesNotHoldItsSpeculativeTarget() {
        val motion = ImeOpeningMotion.opening(148, 965, 0, 160f)
        motion.recordFrame(42, .3f)
        assertFalse(motion.end(55))
        assertFalse(motion.settle(0, 55, true))
        assertTrue(motion.settle(0, 63, false))
        assertEquals(110f, motion.drawAt(63).height)
    }
}
