package dev.lynxlab.edgetoedge

/** Gboard can replace a short opening inset before the first draw after onEnd. */
internal class ImeCorrection {
    enum class Action { APPLY, ANIMATE, KEEP }

    private var firstBottom = -1
    private var lastBottom = 0
    private var justOpened = false
    private var targetHeight = Float.NaN

    var awaitingFrame = false
        private set
    private var interruptedHeight = Float.NaN

    fun beginAnimation(height: Float) {
        reset()
        interruptedHeight = height
    }

    fun recordFrame(
        bottom: Int,
        height: Float,
        progress: Float,
    ): Float {
        if (firstBottom < 0) {
            firstBottom = bottom
            // A replacement animation may restart at either system endpoint.
            // If Android already supplies intermediate geometry, follow it directly.
            if (progress > 0f && progress < 1f) interruptedHeight = Float.NaN
        }
        lastBottom = bottom
        if (!interruptedHeight.isFinite()) return height
        return if (firstBottom == 0) {
            height + interruptedHeight * (1f - progress)
        } else {
            minOf(height, interruptedHeight * progress)
        }
    }

    fun endAnimation(upperBound: Int) {
        awaitingFrame = true
        justOpened = firstBottom >= 0 && lastBottom > firstBottom && lastBottom == upperBound
    }

    fun finishFrame(sync: () -> Unit) {
        awaitingFrame = false
        sync()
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
        // onEnd can expose a stale root inset just before a replacement onPrepare.
        if (awaitingFrame) return Action.KEEP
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
        awaitingFrame = false
        justOpened = false
        complete()
    }
}
