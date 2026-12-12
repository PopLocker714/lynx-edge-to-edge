package dev.lynxlab.edgetoedge

import android.animation.ValueAnimator
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.annotation.RequiresApi
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import com.lynx.tasm.LynxView
import com.lynx.tasm.behavior.Behavior
import com.lynx.tasm.behavior.LynxBehavior
import com.lynx.tasm.behavior.LynxContext
import com.lynx.tasm.behavior.LynxProp
import com.lynx.tasm.behavior.ui.view.AndroidView
import com.lynx.tasm.behavior.ui.view.UIView
import com.lynx.tasm.event.EventsListener
import com.lynx.tasm.event.LynxDetailEvent
import com.lynx.tasm.utils.ContextUtils
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

private val imeMetricsExecutor = ThreadPoolExecutor(0, 1, 1L, TimeUnit.SECONDS, SynchronousQueue())
private val mainHandler = Handler(Looper.getMainLooper())

/** Register with the host's LynxViewBuilder before building the LynxView. */
class KeyboardStickyBehavior : Behavior("lynx-keyboard-sticky-view") {
    override fun createUI(context: LynxContext): UIView = KeyboardStickyUI(context)
}

@LynxBehavior(tagName = ["lynx-keyboard-sticky-view"])
class KeyboardStickyUI(
    private val owner: LynxContext,
) : UIView(owner) {
    override fun onCreateView(context: Context): AndroidView =
        KeyboardStickyContainer(context, { owner.lynxView }) { height, progress ->
            if (events?.containsKey("keyboardmotion") == true) {
                owner.eventEmitter?.sendCustomEvent(
                    LynxDetailEvent(
                        sign,
                        "keyboardmotion",
                        mapOf(
                            "height" to height,
                            "progress" to progress,
                        ),
                    ),
                )
            }
        }

    override fun setEvents(listeners: MutableMap<String, EventsListener>?) {
        val added =
            events?.containsKey("keyboardmotion") != true &&
                listeners?.containsKey("keyboardmotion") == true
        super.setEvents(listeners)
        if (added) (view as? KeyboardStickyContainer)?.emitLastMotion()
    }

    @LynxProp(name = "applied-bottom-inset")
    fun setAppliedBottomInset(inset: Float) {
        (view as KeyboardStickyContainer).appliedInset = inset
    }
}

// Lynx supplies the host and event sink programmatically. XML inflation is unsupported.
@android.annotation.SuppressLint("ViewConstructor")
private class KeyboardStickyContainer(
    context: Context,
    private val hostView: () -> LynxView?,
    private val onMotion: (Float, Float) -> Unit,
) : AndroidView(context) {
    private val ime = WindowInsetsCompat.Type.ime()
    private val position = IntArray(2)
    private var activeAnimation: WindowInsetsAnimationCompat? = null
    private var openExtent = 0
    private var animationBottom: Int? = null
    private var openingMotion: ImeOpeningMotion? = null
    private var interruptedOpening: ImeOpeningMotion? = null
    private var awaitingMetrics = false
    private var observedDraws: ViewTreeObserver? = null
    private var lastDrawnHeight = 0f
    private val expireStaleInset = Runnable { syncSettledInsets() }
    private val correction = ImeCorrection()
    private val finishFrame =
        Runnable {
            correction.finishFrame { syncSettledInsets() }
        }
    private var animator: ValueAnimator? = null
    private var lastHeight = Float.NaN
    private var lastProgress = Float.NaN
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { syncSettledInsets() }
    private val drawListener =
        ViewTreeObserver.OnPreDrawListener {
            drawOpeningMotion()
            lastDrawnHeight = lastHeight.takeIf(Float::isFinite) ?: 0f
            true
        }

    var appliedInset = 0f
        set(value) {
            field = if (value.isFinite()) value.coerceAtLeast(0f) else 0f
            if (lastHeight.isFinite()) applyTranslation(lastHeight)
        }

    private val animationCallback =
        object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            override fun onPrepare(animation: WindowInsetsAnimationCompat) {
                if (animation.typeMask and ime != 0) {
                    val replacing =
                        activeAnimation != null || correction.awaitingFrame || animator != null
                    val interruptedHeight = if (replacing) lastHeight else Float.NaN
                    removeCallbacks(finishFrame)
                    interruptedOpening = openingMotion
                    stopOpeningMotion()
                    animator?.cancel()
                    animator = null
                    correction.beginAnimation(interruptedHeight)
                    activeAnimation = animation
                    animationBottom = null
                }
            }

            override fun onStart(
                animation: WindowInsetsAnimationCompat,
                bounds: WindowInsetsAnimationCompat.BoundsCompat,
            ): WindowInsetsAnimationCompat.BoundsCompat {
                if (activeAnimation === animation) {
                    openExtent = bounds.upperBound.bottom
                    val rootInsets = ViewCompat.getRootWindowInsets(this@KeyboardStickyContainer)
                    val settledBottom = rootInsets?.getInsets(ime)?.bottom
                    interruptedOpening?.let { previous ->
                        if (settledBottom != null) {
                            val extent =
                                if (settledBottom ==
                                    0
                                ) {
                                    maxOf(openExtent, previous.openBottom)
                                } else {
                                    openExtent
                                }
                            openingMotion =
                                ImeOpeningMotion.handoff(
                                    openExtent,
                                    null,
                                    settledBottom,
                                    extent,
                                    lastDrawnHeight,
                                )
                            observeDraws()
                        }
                    }
                    interruptedOpening = null
                    if (Build.VERSION.SDK_INT >= 35 && ValueAnimator.areAnimatorsEnabled() &&
                        bounds.lowerBound.bottom == 0 && openExtent > 0 &&
                        settledBottom == openExtent
                    ) {
                        requestOpeningExtent(animation, openExtent)
                    }
                }
                return bounds
            }

            override fun onProgress(
                insets: WindowInsetsCompat,
                runningAnimations: MutableList<WindowInsetsAnimationCompat>,
            ): WindowInsetsCompat {
                val animation = activeAnimation
                if (animation != null) {
                    val bottom = insets.getInsets(ime).bottom
                    val ownsFrame = runningAnimations.any { it === animation }
                    if (ownsFrame) animationBottom = bottom
                    val motion = openingMotion
                    if (motion != null && ownsFrame) {
                        motion.recordFrame(bottom, animation.interpolatedFraction)
                        postInvalidateOnAnimation()
                    } else if (motion == null) {
                        updateMotion(insets, openExtent)
                    }
                }
                return insets
            }

            override fun onEnd(animation: WindowInsetsAnimationCompat) {
                if (activeAnimation === animation) {
                    activeAnimation = null
                    correction.endAnimation(openExtent)
                    awaitingMetrics = false
                    if (openingMotion?.end(SystemClock.uptimeMillis()) == true) {
                        postDelayed(expireStaleInset, ImeOpeningMotion.STALE_INSET_MS)
                    }
                    stopObservingDrawsIfIdle()
                    postOnAnimation(finishFrame)
                }
            }
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ViewCompat.setWindowInsetsAnimationCallback(this, animationCallback)
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            if (activeAnimation == null) updateMotion(insets, 0)
            insets
        }
        viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        syncSettledInsets()
        ViewCompat.requestApplyInsets(this)
    }

    override fun onDetachedFromWindow() {
        cancelCorrection()
        stopOpeningMotion()
        interruptedOpening = null
        animationBottom = null
        viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        ViewCompat.setOnApplyWindowInsetsListener(this, null)
        ViewCompat.setWindowInsetsAnimationCallback(this, null)
        activeAnimation = null
        lastHeight = Float.NaN
        lastProgress = Float.NaN
        translationY = 0f
        super.onDetachedFromWindow()
    }

    private fun syncSettledInsets() {
        if (activeAnimation != null) return
        ViewCompat.getRootWindowInsets(this)?.let { updateMotion(it, 0) }
    }

    private fun updateMotion(
        insets: WindowInsetsCompat,
        extent: Int,
    ) {
        val host = hostView() ?: return
        val root = rootView
        if (host.height == 0 || host.rootView !== root) return
        root.getLocationInWindow(position)
        val rootY = position[1]
        host.getLocationInWindow(position)
        val y = (position[1] - rootY).toFloat()
        val hostHeight = host.height.toFloat()
        val windowHeight = root.height.toFloat()
        val bottom = insets.getInsets(ime).bottom
        openingMotion?.let { motion ->
            if (motion.settle(bottom, SystemClock.uptimeMillis(), correction.awaitingFrame)) {
                removeCallbacks(expireStaleInset)
                postInvalidateOnAnimation()
            }
            return
        }
        val heightPx = keyboardOverlap(y, hostHeight, windowHeight, bottom.toFloat())
        val openPx = keyboardOverlap(y, hostHeight, windowHeight, extent.toFloat())
        val height = heightPx / resources.displayMetrics.density
        val progress =
            when {
                heightPx == 0f -> 0f
                openPx == 0f -> 1f
                else -> (heightPx / openPx).coerceIn(0f, 1f)
            }
        if (activeAnimation != null) {
            val displayed = correction.recordFrame(bottom, height, progress)
            val displayedProgress =
                if (openPx > 0f && displayed != height) {
                    (displayed * resources.displayMetrics.density / openPx).coerceIn(0f, 1f)
                } else {
                    progress
                }
            renderMotion(displayed, displayedProgress)
            return
        }
        when (correction.settle(bottom, height, lastHeight)) {
            ImeCorrection.Action.KEEP -> return
            ImeCorrection.Action.ANIMATE -> {
                animateCorrection(height)
                return
            }
            ImeCorrection.Action.APPLY -> {
                animator?.cancel()
                animator = null
            }
        }
        renderMotion(height, progress)
    }

    private fun animateCorrection(target: Float) {
        animator?.cancel()
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
            correction.complete()
            renderMotion(target, 1f)
            return
        }
        val animation = ValueAnimator.ofFloat(lastHeight, target)
        animator = animation
        animation.duration = 100L
        animation.interpolator = DecelerateInterpolator(0.75f)
        animation.addUpdateListener {
            val height = it.animatedValue as Float
            if (it.animatedFraction == 1f) {
                correction.complete()
                animator = null
            }
            renderMotion(height, 1f)
        }
        animation.start()
        // The IME is already covering the field. Advance on this draw, before the next vsync.
        val rate = display?.refreshRate ?: return
        if (rate > 0f && animation.isRunning) animation.currentPlayTime = (1000f / rate).toLong()
    }

    private fun cancelCorrection() {
        removeCallbacks(finishFrame)
        correction.reset()
        animator?.cancel()
        animator = null
    }

    @RequiresApi(35)
    private fun requestOpeningExtent(
        animation: WindowInsetsAnimationCompat,
        upper: Int,
    ) {
        if (!isShown) return
        val activity = ContextUtils.getActivity(context) ?: return
        val root = rootView
        if (activity.window.decorView !== root || !root.hasWindowFocus()) return
        val token = windowToken ?: return
        val insets = rootWindowInsets ?: return
        val nativeIme = WindowInsets.Type.ime()
        if (!insets.isVisible(nativeIme)) return
        val frame = insets.frame
        if (root.width != frame.width || root.height != frame.height) return
        if (dockedImeBottom(insets, nativeIme, frame) != upper) return

        val startedAt = SystemClock.uptimeMillis()
        val manager = activity.windowManager
        awaitingMetrics = true
        observeDraws()
        // The server can already know the new extent while the view's animated insets are frozen.
        try {
            imeMetricsExecutor.execute {
                val hint =
                    try {
                        dockedImeBottom(manager.currentWindowMetrics.windowInsets, nativeIme, frame)
                    } catch (_: WindowManager.InvalidDisplayException) {
                        0
                    }
                mainHandler.post {
                    if (activeAnimation !== animation) return@post
                    awaitingMetrics = false
                    val stillOpening =
                        isShown && windowToken === token && rootView === root &&
                            root.hasWindowFocus() &&
                            rootWindowInsets?.getInsets(nativeIme)?.bottom == upper &&
                            root.width == frame.width && root.height == frame.height &&
                            SystemClock.uptimeMillis() - startedAt < ImeOpeningMotion.RAMP_MS
                    if (hint > upper && stillOpening) {
                        val current = openingMotion
                        val motion =
                            if (current == null) {
                                ImeOpeningMotion.opening(upper, hint, startedAt, lastDrawnHeight)
                            } else {
                                ImeOpeningMotion.handoff(upper, hint, hint, hint, lastDrawnHeight)
                            }
                        animationBottom?.let {
                            motion.recordFrame(
                                it,
                                animation.interpolatedFraction,
                            )
                        }
                        openingMotion = motion
                        postInvalidateOnAnimation()
                    }
                    stopObservingDrawsIfIdle()
                }
            }
        } catch (_: RejectedExecutionException) {
            // A previous window query is still in flight. Insets callbacks continue as usual.
            awaitingMetrics = false
            stopObservingDrawsIfIdle()
        }
    }

    @RequiresApi(35)
    private fun dockedImeBottom(
        insets: WindowInsets,
        imeType: Int,
        frame: Size,
    ): Int {
        if (!insets.isVisible(imeType) || insets.frame != frame) return 0
        val bottom = insets.getInsets(imeType).bottom
        if (bottom <= 0) return 0
        val rect = insets.getBoundingRects(imeType).singleOrNull() ?: return 0
        return if (rect.left == 0 && rect.right == frame.width && rect.bottom == frame.height &&
            rect.height() == bottom
        ) {
            bottom
        } else {
            0
        }
    }

    private fun drawOpeningMotion() {
        val motion = openingMotion ?: return
        val host = hostView() ?: return
        val root = rootView
        if (host.height == 0 || host.rootView !== root) return
        root.getLocationInWindow(position)
        val rootY = position[1]
        host.getLocationInWindow(position)
        val y = (position[1] - rootY).toFloat()
        val density = resources.displayMetrics.density
        val frame =
            motion.draw(SystemClock.uptimeMillis()) { bottom ->
                keyboardOverlap(y, host.height.toFloat(), root.height.toFloat(), bottom) / density
            } ?: return
        renderMotion(frame.height, frame.progress)
        if (frame.complete) {
            stopOpeningMotion()
            correction.reset()
        } else if (frame.needsAnotherFrame) {
            postInvalidateOnAnimation()
        }
    }

    private fun observeDraws() {
        if (observedDraws != null) return
        if (openingMotion == null) lastDrawnHeight = lastHeight.takeIf(Float::isFinite) ?: 0f
        observedDraws = viewTreeObserver.also { it.addOnPreDrawListener(drawListener) }
    }

    private fun stopOpeningMotion() {
        removeCallbacks(expireStaleInset)
        openingMotion = null
        awaitingMetrics = false
        stopObservingDrawsIfIdle()
    }

    private fun stopObservingDrawsIfIdle() {
        if (openingMotion != null || awaitingMetrics) return
        observedDraws?.takeIf { it.isAlive }?.removeOnPreDrawListener(drawListener)
        observedDraws = null
    }

    private fun renderMotion(
        height: Float,
        progress: Float,
    ) {
        applyTranslation(height)
        if (lastHeight != height || lastProgress != progress) {
            lastHeight = height
            lastProgress = progress
            onMotion(height, progress)
        }
    }

    fun emitLastMotion() {
        if (isAttachedToWindow && lastHeight.isFinite()) onMotion(lastHeight, lastProgress)
    }

    private fun applyTranslation(height: Float) {
        translationY = -(height - appliedInset).coerceAtLeast(0f) * resources.displayMetrics.density
    }
}
