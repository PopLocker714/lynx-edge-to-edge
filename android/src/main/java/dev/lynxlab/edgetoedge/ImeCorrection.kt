package dev.lynxlab.edgetoedge

/** Gboard can replace a short opening inset before the first draw after onEnd. */
internal class ImeCorrection {
    enum class Action { APPLY, ANIMATE, KEEP }

    private var firstBottom = -1
    private var lastBottom = 0
    private var justOpened = false
    private var targetHeight = Float.NaN

    private var interruptedHeight = Float.NaN

    fun beginAnimation(height: Float) {
        interruptedHeight = height
    }

    fun recordFrame(
        bottom: Int,
        height: Float,
        progress: Float,
    ): Float {
        if (firstBottom < 0) firstBottom = bottom
        lastBottom = bottom
        // Back can start from the full system inset while the panel is still catching up.
        if (interruptedHeight.isFinite() && firstBottom > 0) {
            return minOf(height, interruptedHeight * progress)
        }
        return height
    }

    fun endAnimation(upperBound: Int) {
        justOpened = firstBottom >= 0 && lastBottom > firstBottom && lastBottom == upperBound
    }

    fun finishFrame() {
        justOpened = false
    }

    fun settle(
        bottom: Int,
        height: Float,
        displayed: Float,
    ): Action {
        // Layout and apply-insets callbacks can repeat the target during interpolation.
        if (height == targetHeight) return Action.KEEP
        if (justOpened && bottom > lastBottom && height > displayed && displayed > 0f) {
            justOpened = false
            targetHeight = height
            return Action.ANIMATE
        }
        if (bottom < lastBottom) justOpened = false
        complete()
        return Action.APPLY
    }

    fun complete() {
        targetHeight = Float.NaN
    }

    fun reset() {
        interruptedHeight = Float.NaN
        firstBottom = -1
        lastBottom = 0
        justOpened = false
        complete()
    }
}
