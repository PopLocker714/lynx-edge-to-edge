package dev.lynxlab.edgetoedge

import android.animation.ValueAnimator
import android.content.Context
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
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
    private val correction = ImeCorrection()
    private val finishFrame =
        Runnable {
            correction.finishFrame { syncSettledInsets() }
        }
    private var animator: ValueAnimator? = null
    private var lastHeight = Float.NaN
    private var lastProgress = Float.NaN
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { syncSettledInsets() }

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
                    animator?.cancel()
                    animator = null
                    correction.beginAnimation(interruptedHeight)
                    activeAnimation = animation
                }
            }

            override fun onStart(
                animation: WindowInsetsAnimationCompat,
                bounds: WindowInsetsAnimationCompat.BoundsCompat,
            ): WindowInsetsAnimationCompat.BoundsCompat {
                if (animation.typeMask and ime != 0) {
                    activeAnimation = animation
                    openExtent = bounds.upperBound.bottom
                }
                return bounds
            }

            override fun onProgress(
                insets: WindowInsetsCompat,
                runningAnimations: MutableList<WindowInsetsAnimationCompat>,
            ): WindowInsetsCompat {
                if (activeAnimation != null) updateMotion(insets, openExtent)
                return insets
            }

            override fun onEnd(animation: WindowInsetsAnimationCompat) {
                if (activeAnimation === animation) {
                    activeAnimation = null
                    correction.endAnimation(openExtent)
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
        if (android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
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
