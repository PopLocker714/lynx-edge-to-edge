package dev.lynxlab.edgetoedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeOpeningMotionTest {
    private val density = 2.625f

    private fun ImeOpeningMotion.nextFrame(): ImeOpeningMotion.Frame =
        requireNotNull(draw { it / density })

    @Test
    fun endpointAfterRegrantCannotMoveTheWholePanelInOneDraw() {
        for (rate in listOf(60f, 90f, 120f)) {
            val motion = ImeOpeningMotion.reopen(960, 0f)
            val step = 320f / (4f * rate / 60f)
            motion.recordFrame(960, 1f)
            var frame = requireNotNull(motion.draw(0f, rate) { it / 3f })
            assertEquals(step, frame.height, .001f)
            assertEquals(step / 320f, frame.progress, .001f)
            assertFalse(motion.end(300))
            assertFalse(motion.settle(960, 300, true))
            assertTrue(motion.settle(960, 310, false))
            repeat(10) {
                if (!frame.complete) {
                    val previous = frame.height
                    frame = requireNotNull(motion.draw(previous, rate) { it / 3f })
                    assertTrue(frame.height > previous)
                    assertTrue(frame.height - previous <= step + .001f)
                    assertEquals(frame.height / 320f, frame.progress, .001f)
                }
            }
            assertTrue(frame.complete)
            assertEquals(320f, frame.height)
        }
    }

    @Test
    fun missingReopenSamplesDoNotSnapOnSettle() {
        val motion = ImeOpeningMotion.reopen(900, 0f)
        assertFalse(motion.end(300))
        assertNull(motion.draw(0f, 60f) { it / 3f })
        assertTrue(motion.settle(900, 310, false))
        val first = requireNotNull(motion.draw(0f, 60f) { it / 3f })
        assertEquals(75f, first.height)
        assertEquals(.25f, first.progress)
        assertTrue(first.needsAnotherFrame)
    }

    @Test
    fun withdrawnShowFinishesTheVisibleDescentBeforeAcceptingARegrant() {
        for (rate in listOf(60f, 90f, 120f)) {
            val motion = ImeOpeningMotion.reopen(965, 60f)
            var shown = 60f
            for (bottom in listOf(0, 8, 36, 111, 211, 316, 415, 518)) {
                motion.recordFrame(bottom, bottom / 965f, confirmed = false)
                val frame = requireNotNull(motion.draw(shown, rate) { it / density })
                if (shown > 0) assertTrue(frame.height < shown)
                assertTrue(frame.height in 0f..shown)
                assertEquals(frame, motion.draw(shown, rate) { it / density })
                shown = frame.height
            }
            assertEquals(0f, shown)
            motion.recordFrame(95, .1f)
            assertEquals(95f / density, motion.draw(shown, rate) { it / density }?.height)
        }
    }

    @Test
    fun aBriefRegrantDoesNotDropTheRemainingHeightInOneStep() {
        val motion = ImeOpeningMotion.reopen(965, 54f)
        motion.recordFrame(0, 0f, confirmed = true)
        val granted = requireNotNull(motion.draw(54f, 120f) { it / density })
        assertEquals(47.25f, granted.height)
        motion.recordFrame(8, .01f, confirmed = false)
        val withdrawn = requireNotNull(motion.draw(granted.height, 120f) { it / density })
        assertEquals(40.5f, withdrawn.height)
    }

    @Test
    fun repeatedInterruptionUsesTheRemainingDescentAndTheNewAnchor() {
        val close = ImeOpeningMotion.handoff(965, null, 0, 965, 180f)
        val reopen = requireNotNull(close.replacement(965, 965, 54f))
        reopen.recordFrame(0, 0f, confirmed = false)
        val first = requireNotNull(reopen.draw(54f, 120f) { it / density })
        assertEquals(47.25f, first.height)
        reopen.recordFrame(100, .1f, confirmed = false)
        val second = requireNotNull(reopen.draw(first.height, 120f) { it / density })
        assertEquals(40.5f, second.height)
        reopen.recordFrame(220, .2f)
        val granted = requireNotNull(reopen.draw(second.height, 120f) { it / density })
        assertEquals(second.height, granted.height)
    }

    @Test
    fun aSmallInitialInsetCannotStallSettlingAfterARegrant() {
        val motion = ImeOpeningMotion.reopen(900, 0.1f)
        motion.recordFrame(750, .85f)
        val shown = requireNotNull(motion.draw(.1f, 120f) { it / 3f })
        assertTrue(shown.height > 37f)
        motion.end(300)
        assertTrue(motion.settle(0, 305, false))
        val closing = requireNotNull(motion.draw(shown.height, 120f) { it / 3f })
        val closed = requireNotNull(motion.draw(closing.height, 120f) { it / 3f })
        assertEquals(0f, closed.height)
        assertTrue(closed.complete)
    }

    @Test
    fun backDuringAReopenSettleStartsAtTheLastDrawnHeight() {
        val motion = ImeOpeningMotion.reopen(900, 0f)
        motion.end(300)
        assertTrue(motion.settle(900, 310, false))
        val shown = requireNotNull(motion.draw(0f, 60f) { it / 3f })
        assertEquals(75f, shown.height)
        assertNull(motion.replacement(900, 900, shown.height))

        val closing = requireNotNull(motion.replacement(900, 0, shown.height))
        closing.recordFrame(900, 0f)
        val first = requireNotNull(closing.draw(shown.height, 60f) { it / 3f })
        assertEquals(shown.height, first.height)
        assertEquals(shown.progress, first.progress)
        closing.recordFrame(450, .5f)
        val second = requireNotNull(closing.draw(first.height, 60f) { it / 3f })
        assertEquals(37.5f, second.height)
        closing.recordFrame(0, 1f)
        assertEquals(0f, closing.draw(second.height, 60f) { it / 3f }?.height)
    }

    @Test
    fun severalCallbacksBeforeADrawSpendOneStep() {
        val motion = ImeOpeningMotion.opening(148, 965, 0f)
        motion.recordFrame(0, 0f)
        motion.recordFrame(0, .1f)
        motion.recordFrame(148, .9f)
        assertEquals(50f, motion.nextFrame().height)
        assertEquals(100f, motion.nextFrame().height)
    }

    @Test
    fun lateMeasurementIsBoundedByOneRefreshIntervalOfTheHostOverlap() {
        for (rate in listOf(60f, 90f, 120f)) {
            val motion = ImeOpeningMotion.opening(180, 1180, 0f)
            motion.recordFrame(150, .8f)
            // The Lynx host ends 280 physical pixels above the window edge.
            val oneStep = 300f / (4f * rate / 60f)

            fun sample() =
                requireNotNull(
                    motion.draw(0f, rate) {
                        (it - 280f).coerceAtLeast(0f) /
                            3f
                    },
                )
            val frame = sample()
            assertEquals(oneStep, frame.height, .001f)
            assertEquals(oneStep / 300f, frame.progress, .001f)
            assertEquals(frame, sample())
            assertFalse(frame.complete)
        }
    }

    @Test
    fun missingDisplayRateKeepsTheBoundedFallback() {
        for (rate in listOf(null, 0f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val motion = ImeOpeningMotion.opening(80, 600, 0f)
            motion.recordFrame(80, 1f)
            assertEquals(50f, motion.draw(0f, rate) { it }?.height)
        }
    }

    @Test
    fun correctedExtentPreservesTheRemainingImeTranslation() {
        val motion = ImeOpeningMotion.opening(240, 840, 220f)
        // 840 - (240 - 60) = 660 physical pixels, or 220 dp.
        motion.recordFrame(60, .25f)
        val initial = requireNotNull(motion.draw(220f, 120f) { it / 3f })
        assertEquals(220f, initial.height)
        assertFalse(initial.needsAnotherFrame)
        motion.recordFrame(120, .50f)
        val next = requireNotNull(motion.draw(initial.height, 120f) { it / 3f })
        assertEquals(240f, next.height)
        assertEquals(240f / 280f, next.progress, .001f)
    }

    @Test
    fun repeatedInsetsBeforeLayoutCannotSpendAnotherStep() {
        val motion = ImeOpeningMotion.opening(120, 880, 30f)
        motion.recordFrame(60, 0.5f)
        assertEquals(80f, motion.draw(30f) { it / density }?.height)
        motion.recordFrame(95, 0.8f)
        assertEquals(80f, motion.draw(30f) { it / density }?.height)
        assertEquals(130f, motion.draw(80f) { it / density }?.height)
    }

    @Test
    fun closingStartsAtLastDrawnHeightWithEitherSystemExtent() {
        for (extent in listOf(148, 965)) {
            val motion = ImeOpeningMotion.handoff(extent, null, 0, 965, 160f)
            motion.recordFrame(extent, .1f)
            motion.recordFrame(extent / 2, .2f)
            assertEquals(160f, motion.nextFrame().height)
            motion.recordFrame(extent / 3, .6f)
            assertEquals(110f, motion.nextFrame().height)
            assertEquals(80f, motion.nextFrame().height, .001f)
            motion.recordFrame(0, 1f)
            assertEquals(30f, motion.nextFrame().height, .001f)
            assertEquals(0f, motion.nextFrame().height)
        }
    }

    @Test
    fun reopeningUsesTheNewTargetAndStartsAtLastDrawnHeight() {
        val motion = ImeOpeningMotion.handoff(148, 965, 965, 965, 90f)
        motion.recordFrame(0, .2f)
        assertEquals(90f, motion.nextFrame().height)
        motion.recordFrame(69, .6f)
        assertEquals(140f, motion.nextFrame().height)
        assertTrue(motion.nextFrame().needsAnotherFrame)
        motion.recordFrame(148, 1f)
        assertTrue(motion.end(300))
        assertFalse(motion.settle(148, 301, false))
        assertTrue(motion.settle(965, 302, true))
        assertFalse(motion.settle(965, 302, false))
        repeat(5) { motion.nextFrame() }
        assertEquals(965f / density, motion.nextFrame().height)
        assertTrue(motion.nextFrame().complete)
    }

    @Test
    fun reopeningDoesNotMoveDownTowardAShortInsetBeforeItSettles() {
        val close = ImeOpeningMotion.handoff(965, null, 0, 965, 160f)
        close.recordFrame(965, 0f)
        close.nextFrame()
        close.recordFrame(483, .5f)
        val interruptedHeight = close.nextFrame().height
        assertEquals(110f, interruptedHeight)

        val reopen = ImeOpeningMotion.handoff(148, null, 148, 148, interruptedHeight)
        reopen.recordFrame(0, 0f)
        assertEquals(interruptedHeight, reopen.nextFrame().height)
        reopen.recordFrame(148, 1f)
        assertEquals(interruptedHeight, reopen.nextFrame().height)
        assertFalse(reopen.end(300))
        assertFalse(reopen.settle(148, 300, true))
        assertTrue(reopen.settle(148, 308, false))
        assertEquals(60f, reopen.nextFrame().height)
        assertEquals(148f / density, reopen.nextFrame().height)
    }

    @Test
    fun staleInsetExpiresAndDuplicateLayoutsDoNotRestartReconciliation() {
        val motion = ImeOpeningMotion.opening(148, 965, 965f / density)
        motion.recordFrame(148, 1f)
        assertTrue(motion.end(300))
        assertFalse(motion.settle(148, 379, false))
        assertNull(motion.draw { it / density })
        assertTrue(motion.settle(148, 380, false))
        assertEquals(965f / density - 50f, motion.nextFrame().height)
        assertFalse(motion.settle(148, 381, false))
        assertEquals(965f / density - 100f, motion.nextFrame().height)
    }

    @Test
    fun anInterruptedOpeningDoesNotHoldItsSpeculativeTarget() {
        val motion = ImeOpeningMotion.opening(148, 965, 160f)
        motion.recordFrame(42, .3f)
        assertFalse(motion.end(55))
        assertFalse(motion.settle(0, 55, true))
        assertTrue(motion.settle(0, 63, false))
        assertEquals(110f, motion.nextFrame().height)
    }
}
