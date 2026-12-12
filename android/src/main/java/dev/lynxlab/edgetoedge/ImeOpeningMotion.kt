package dev.lynxlab.edgetoedge

/** Owns the drawn height until an early IME measurement is reconciled with the window insets. */
internal class ImeOpeningMotion private constructor(
    val openBottom: Int,
    private val targetBottom: Int,
    private val hint: Hint?,
    private val handoffAnchor: Float?,
    initialHeight: Float,
) {
    private data class Hint(
        val rawUpper: Int,
        val startedAt: Long,
    )

    data class Frame(
        val height: Float,
        val progress: Float,
        val complete: Boolean,
        val needsAnotherFrame: Boolean,
    )

    private var drawnHeight = initialHeight
    private var firstFraction: Float? = null
    private var animationFraction = 0f
    private var rawBottom: Int? = null
    private var ended = false
    private var keepStaleUntil: Long? = null
    private var settledBottom: Int? = null

    fun recordFrame(
        bottom: Int,
        animationFraction: Float,
    ) {
        rawBottom = bottom
        this.animationFraction = animationFraction.coerceIn(this.animationFraction, 1f)
    }

    fun end(now: Long): Boolean {
        ended = true
        if (hint == null || rawBottom != hint.rawUpper) return false
        keepStaleUntil = now + STALE_INSET_MS
        return true
    }

    fun settle(
        bottom: Int,
        now: Long,
        awaitingFrame: Boolean,
    ): Boolean {
        if (settledBottom == bottom) return false
        val unconfirmedHandoff = handoffAnchor != null && hint == null
        if (awaitingFrame && (bottom != targetBottom || unconfirmedHandoff)) return false
        val deadline = keepStaleUntil
        if (hint?.rawUpper == bottom && deadline != null && now < deadline) return false
        keepStaleUntil = null
        settledBottom = bottom
        return true
    }

    fun draw(
        now: Long,
        overlap: (Float) -> Float,
    ): Frame? {
        val settled = settledBottom
        val sampled = rawBottom
        val openHeight = overlap(openBottom.toFloat())
        val elapsed = if (hint != null) (now - hint.startedAt).coerceAtLeast(0L) else 0L
        val desired =
            when {
                settled != null -> overlap(settled.toFloat())
                ended || sampled == null -> return null
                handoffAnchor != null -> {
                    val targetHeight = overlap(targetBottom.toFloat())
                    // A stale opening bound below the anchor must not reverse the panel again.
                    val endHeight =
                        when {
                            targetBottom > 0 -> maxOf(targetHeight, handoffAnchor)
                            else -> targetHeight
                        }
                    val first = firstFraction ?: animationFraction.also { firstFraction = it }
                    val remaining = 1f - first
                    val fraction =
                        when {
                            remaining > 0f -> (animationFraction - first) / remaining
                            else -> 0f
                        }
                    handoffAnchor + (endHeight - handoffAnchor) * fraction
                }
                hint != null -> {
                    val bottom = sampled.coerceIn(0, hint.rawUpper)
                    val systemProgress = bottom.toFloat() / hint.rawUpper
                    val rampProgress = (elapsed / RAMP_MS.toFloat()).coerceAtMost(1f)
                    val estimated =
                        bottom +
                            (targetBottom - hint.rawUpper) * maxOf(systemProgress, rampProgress)
                    overlap(estimated)
                }
                else -> return null
            }
        drawnHeight =
            desired.coerceIn(maxOf(0f, drawnHeight - MAX_STEP_DP), drawnHeight + MAX_STEP_DP)
        val complete = settled != null && drawnHeight == desired
        val progress =
            when {
                drawnHeight == 0f -> 0f
                (settled != null && settled > 0) || openHeight == 0f -> 1f
                else -> (drawnHeight / openHeight).coerceIn(0f, 1f)
            }
        val rampRunning = !ended && handoffAnchor == null && elapsed < RAMP_MS
        return Frame(drawnHeight, progress, complete, drawnHeight != desired || rampRunning)
    }

    companion object {
        private const val MAX_STEP_DP = 50f
        const val RAMP_MS = 80L
        const val STALE_INSET_MS = 80L

        fun opening(
            rawUpper: Int,
            hint: Int,
            startedAt: Long,
            initialHeight: Float,
        ): ImeOpeningMotion =
            ImeOpeningMotion(hint, hint, Hint(rawUpper, startedAt), null, initialHeight)

        fun handoff(
            rawUpper: Int,
            hint: Int?,
            targetBottom: Int,
            openBottom: Int,
            initialHeight: Float,
        ): ImeOpeningMotion =
            ImeOpeningMotion(
                openBottom,
                targetBottom,
                hint?.let { Hint(rawUpper, 0L) },
                initialHeight,
                initialHeight,
            )
    }
}
