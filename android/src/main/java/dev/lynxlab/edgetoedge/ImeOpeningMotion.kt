package dev.lynxlab.edgetoedge

/** Owns the drawn height until an early IME measurement is reconciled with the window insets. */
internal class ImeOpeningMotion private constructor(
    val openBottom: Int,
    private val targetBottom: Int,
    private val rawUpper: Int?,
    private var handoffAnchor: Float?,
    private val initialHeight: Float,
) {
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
    private var confirmed = true
    private var ended = false
    private var keepStaleUntil: Long? = null
    private var settledBottom: Int? = null

    val isHandoff: Boolean get() = handoffAnchor != null
    private val isReopen: Boolean get() = handoffAnchor == null && rawUpper == null

    fun replacement(
        upper: Int,
        target: Int,
        lastDrawnHeight: Float,
    ): ImeOpeningMotion? {
        // A reissued show gets fresh insets. Back must keep the actual anchor even after onEnd.
        if (isReopen && target > 0) return null
        val extent = if (target == 0) maxOf(upper, openBottom) else upper
        return handoff(upper, null, target, extent, lastDrawnHeight)
    }

    fun recordFrame(
        bottom: Int,
        animationFraction: Float,
        confirmed: Boolean = true,
    ) {
        rawBottom = bottom
        this.confirmed = confirmed
        this.animationFraction = animationFraction.coerceIn(this.animationFraction, 1f)
    }

    fun end(now: Long): Boolean {
        ended = true
        if (rawUpper == null || rawBottom != rawUpper) return false
        keepStaleUntil = now + STALE_INSET_MS
        return true
    }

    fun settle(
        bottom: Int,
        now: Long,
        awaitingFrame: Boolean,
    ): Boolean {
        if (settledBottom == bottom) return false
        val unconfirmedHandoff = rawUpper == null
        if (awaitingFrame && (bottom != targetBottom || unconfirmedHandoff)) return false
        val deadline = keepStaleUntil
        if (rawUpper == bottom && deadline != null && now < deadline) return false
        keepStaleUntil = null
        settledBottom = bottom
        return true
    }

    fun draw(
        lastDrawnHeight: Float = drawnHeight,
        refreshRate: Float? = null,
        overlap: (Float) -> Float,
    ): Frame? {
        val settled = settledBottom
        val sampled = rawBottom
        val anchor = handoffAnchor
        val openHeight = overlap(openBottom.toFloat())
        val desired =
            when {
                settled != null -> overlap(settled.toFloat())
                ended || sampled == null -> return null
                // A withdrawn show can report rising insets while the IME is gone. Allow the
                // interrupted descent to finish using those frames, never their false rise.
                !confirmed -> 0f
                anchor != null -> {
                    val targetHeight = overlap(targetBottom.toFloat())
                    // A stale opening bound below the anchor must not reverse the panel again.
                    val endHeight =
                        when {
                            targetBottom > 0 -> maxOf(targetHeight, anchor)
                            else -> targetHeight
                        }
                    val first = firstFraction ?: animationFraction.also { firstFraction = it }
                    val remaining = 1f - first
                    val fraction =
                        when {
                            remaining > 0f -> (animationFraction - first) / remaining
                            else -> 0f
                        }
                    anchor + (endHeight - anchor) * fraction
                }
                rawUpper != null -> {
                    // The IME surface is translated by its remaining inset distance. A newer
                    // docked extent changes the origin, not the distance still to travel.
                    val remaining = rawUpper - sampled.coerceIn(0, rawUpper)
                    overlap((targetBottom - remaining).toFloat())
                }
                // A re-grant can start anywhere in the old trajectory, including its endpoint.
                else -> overlap(sampled.toFloat())
            }
        // More than one IME callback can arrive before a single draw.
        // A control grant may precede the zero target by one callback. Until the panel
        // reverses, limit descent by the remaining hide distance, even for that sample.
        val descending =
            settled == null && (!confirmed || isReopen) &&
                desired < lastDrawnHeight && lastDrawnHeight <= initialHeight
        val step = maxStep(refreshRate, openHeight, settled != null, descending)
        drawnHeight = desired.coerceIn(maxOf(0f, lastDrawnHeight - step), lastDrawnHeight + step)
        if (!confirmed && isHandoff) {
            // A second interruption can occur while a correction is already being reversed.
            handoffAnchor = drawnHeight
            firstFraction = null
        }
        val complete = settled != null && drawnHeight == desired
        val progress =
            when {
                drawnHeight == 0f -> 0f
                openHeight == 0f -> 1f
                settled != null && settled > 0 && (!isReopen || complete) -> 1f
                else -> (drawnHeight / openHeight).coerceIn(0f, 1f)
            }
        return Frame(drawnHeight, progress, complete, drawnHeight != desired)
    }

    private fun maxStep(
        rate: Float?,
        openHeight: Float,
        settled: Boolean,
        descending: Boolean,
    ): Float {
        if (rate == null || !rate.isFinite() || rate <= 0f || openHeight <= 0f) return MAX_STEP_DP
        // A normal reopen can travel a quarter of its extent in one 60 Hz frame. Limit only
        // discontinuities, including a late first sample, and scale the limit with refresh rate.
        if (!descending && (isHandoff || (settled && !isReopen))) return MAX_STEP_DP
        val extent = if (descending) minOf(initialHeight, openHeight) else openHeight
        return extent / (4f * rate / 60f).coerceAtLeast(4f)
    }

    companion object {
        private const val MAX_STEP_DP = 50f
        const val STALE_INSET_MS = 80L

        fun reopen(
            upper: Int,
            initialHeight: Float,
        ): ImeOpeningMotion = ImeOpeningMotion(upper, upper, null, null, initialHeight)

        fun opening(
            rawUpper: Int,
            hint: Int,
            initialHeight: Float,
        ): ImeOpeningMotion = ImeOpeningMotion(hint, hint, rawUpper, null, initialHeight)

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
                hint?.let { rawUpper },
                initialHeight,
                initialHeight,
            )
    }
}
