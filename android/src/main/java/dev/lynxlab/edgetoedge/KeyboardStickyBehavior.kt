package dev.lynxlab.edgetoedge

import android.animation.ValueAnimator
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowInsetsController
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
    private var initialProgress = true
    private var openingMotion: ImeOpeningMotion? = null
    private var interruptedOpening: ImeOpeningMotion? = null
    private var pendingExtent: ImeExtentQuery? = null
    private var preparedExtent: ImeExtentQuery? = null
    private var refreshExtentOnControl = false
    private var observedDraws: ViewTreeObserver? = null
    private var lastDrawnHeight = 0f
    private var lastDrawnProgress = 0f
    private val advanceSettledMotion = Runnable { advanceOpeningMotion() }
    private val expireStaleInset = Runnable { syncSettledInsets() }
    private val correction = ImeCorrection()
    private val reopen = ImeReopen()
    private var removeControlsListener: (() -> Unit)? = null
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
            // Observation only. Lynx needs the motion event before this traversal's layout.
            rememberDraw()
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
                        activeAnimation != null || correction.awaitingFrame ||
                            animator != null || openingMotion != null
                    val interruptedHeight =
                        when {
                            openingMotion != null -> lastDrawnHeight
                            replacing -> lastHeight
                            else -> Float.NaN
                        }
                    reopen.prepare(replacing)
                    removeCallbacks(finishFrame)
                    interruptedOpening = openingMotion
                    stopOpeningMotion()
                    animator?.cancel()
                    animator = null
                    correction.beginAnimation(interruptedHeight)
                    activeAnimation = animation
                    initialProgress = true
                    if (!replacing && lastHeight == 0f && Build.VERSION.SDK_INT >= 35 &&
                        ValueAnimator.areAnimatorsEnabled()
                    ) {
                        preparedExtent = ImeExtentQuery.start(this@KeyboardStickyContainer)
                    }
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
                    reopen.start(settledBottom, openExtent)
                    // A read started in prepare can finish between inset dispatch and pre-draw.
                    // Keep the result for the next progress callback without moving during layout.
                    if (Build.VERSION.SDK_INT >= 35 && preparedExtent?.ready == true &&
                        openingMotion == null && settledBottom == openExtent &&
                        bounds.lowerBound.bottom == 0
                    ) {
                        observeDraws()
                        pendingExtent = preparedExtent
                        consumeOpeningExtent()
                    }
                    val appliedEarly = openingMotion != null
                    val handoff =
                        settledBottom?.let {
                            interruptedOpening?.replacement(openExtent, it, lastDrawnHeight)
                        }
                    if (handoff != null) {
                        openingMotion = handoff
                        observeDraws()
                    } else if (reopen.tracking) {
                        observeDraws()
                        openingMotion = ImeOpeningMotion.reopen(openExtent, lastDrawnHeight)
                    }
                    interruptedOpening = null
                    if (!appliedEarly && Build.VERSION.SDK_INT >= 35 &&
                        ValueAnimator.areAnimatorsEnabled() &&
                        bounds.lowerBound.bottom == 0 && openExtent > 0 &&
                        settledBottom == openExtent
                    ) {
                        // The server might still have had stale geometry at onPrepare.
                        pendingExtent = ImeExtentQuery.start(this@KeyboardStickyContainer)
                        refreshExtentOnControl = openingMotion == null
                        if (pendingExtent != null) observeDraws()
                    }
                    preparedExtent = null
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
                    if (runningAnimations.none { it === animation }) return insets
                    val firstFrame = initialProgress
                    initialProgress = false
                    val grantPendingOrHidden =
                        Build.VERSION.SDK_INT >= 35 && reopen.waitingForControl &&
                            pendingExtent?.blocksReopen(this@KeyboardStickyContainer) == true
                    val confirmed = reopen.acceptsFrame(grantPendingOrHidden)
                    if (confirmed && !firstFrame && pendingExtent != null &&
                        Build.VERSION.SDK_INT >= 35
                    ) {
                        consumeOpeningExtent()
                    }
                    val motion = openingMotion
                    if (motion != null) {
                        motion.recordFrame(bottom, animation.interpolatedFraction, confirmed)
                        // onStart dispatches its initial progress during pre-draw.
                        if (!firstFrame || (motion.isHandoff && confirmed)) advanceOpeningMotion()
                    } else if (confirmed) {
                        updateMotion(insets, openExtent)
                    }
                }
                return insets
            }

            override fun onEnd(animation: WindowInsetsAnimationCompat) {
                if (activeAnimation === animation) {
                    activeAnimation = null
                    correction.endAnimation(openExtent)
                    refreshExtentOnControl = false
                    preparedExtent = null
                    pendingExtent = null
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
        if (Build.VERSION.SDK_INT >= 30) observeControls()
        ViewCompat.setWindowInsetsAnimationCallback(this, animationCallback)
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            if (activeAnimation != null && reopen.apply(insets.getInsets(ime).bottom) &&
                lastHeight > lastDrawnHeight
            ) {
                // onProgress and a revoked target can arrive inside the same traversal.
                // Undo both provisional outputs before the panel or its spacer can be drawn.
                renderMotion(lastDrawnHeight, lastDrawnProgress)
            }
            if (Build.VERSION.SDK_INT >= 35 && preparedExtent != null && openingMotion == null) {
                applyPreparedExtent(insets)
            }
            if (activeAnimation == null) updateMotion(insets, 0)
            insets
        }
        viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        syncSettledInsets()
        ViewCompat.requestApplyInsets(this)
    }

    override fun onDetachedFromWindow() {
        removeControlsListener?.invoke()
        removeControlsListener = null
        reopen.reset()
        cancelCorrection()
        stopOpeningMotion()
        interruptedOpening = null
        viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        ViewCompat.setOnApplyWindowInsetsListener(this, null)
        ViewCompat.setWindowInsetsAnimationCallback(this, null)
        activeAnimation = null
        lastHeight = Float.NaN
        lastProgress = Float.NaN
        translationY = 0f
        super.onDetachedFromWindow()
    }

    @RequiresApi(30)
    private fun observeControls() {
        val controller = windowInsetsController ?: return
        val listener =
            WindowInsetsController.OnControllableInsetsChangedListener { _, types ->
                val navigation = types and WindowInsets.Type.navigationBars() != 0
                val controlsIme = types and WindowInsets.Type.ime() != 0
                reopen.controlsChanged(navigation.takeIf { controlsIme })
                if (Build.VERSION.SDK_INT >= 35 && controlsIme && !navigation &&
                    reopen.waitingForControl
                ) {
                    // Control can return several frames before the window server withdraws a
                    // provisional show. Only a fresh read for this grant can veto that rise.
                    pendingExtent = ImeExtentQuery.start(this)
                } else if (Build.VERSION.SDK_INT >= 35 && controlsIme && refreshExtentOnControl) {
                    // Control may be reissued after both initial reads saw the old geometry.
                    // Use the signal to refresh once. Its type mask says nothing about height.
                    refreshExtentOnControl = false
                    ImeExtentQuery.start(this)?.let {
                        pendingExtent = it
                        observeDraws()
                    }
                }
            }
        controller.addOnControllableInsetsChangedListener(listener)
        removeControlsListener = { controller.removeOnControllableInsetsChangedListener(listener) }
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
                removeCallbacks(advanceSettledMotion)
                postOnAnimation(advanceSettledMotion)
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
    private fun applyPreparedExtent(insets: WindowInsetsCompat) {
        val query = preparedExtent ?: return
        val native = insets.toWindowInsets() ?: return
        val upper = insets.getInsets(ime).bottom
        val hint = query.largerExtent(this, native, upper) ?: return
        // We still have a layout pass in this traversal. The first onProgress will be too late.
        observeDraws()
        val motion = ImeOpeningMotion.opening(upper, hint, lastDrawnHeight)
        motion.recordFrame(0, 0f)
        openingMotion = motion
        advanceOpeningMotion()
    }

    @RequiresApi(35)
    private fun consumeOpeningExtent() {
        val query = pendingExtent ?: return
        if (!query.ready) return
        pendingExtent = null
        // Consume on the IME callback itself. Posting a main-thread task can miss this layout.
        val upper = openExtent
        val hint = rootWindowInsets?.let { query.largerExtent(this, it, upper) }
        if (hint != null) {
            refreshExtentOnControl = false
            openingMotion =
                if (openingMotion == null) {
                    ImeOpeningMotion.opening(upper, hint, lastDrawnHeight)
                } else {
                    ImeOpeningMotion.handoff(upper, hint, hint, hint, lastDrawnHeight)
                }
        }
        stopObservingDrawsIfIdle()
    }

    private fun advanceOpeningMotion() {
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
            motion.draw(
                lastDrawnHeight,
                display?.refreshRate,
            ) { bottom ->
                keyboardOverlap(y, host.height.toFloat(), root.height.toFloat(), bottom) / density
            } ?: return
        renderMotion(frame.height, frame.progress)
        if (frame.complete) {
            stopOpeningMotion()
            correction.reset()
        } else if (activeAnimation == null && frame.needsAnotherFrame) {
            // appliedInset can absorb the entire step. Without a layout listener or a changed
            // translation the frame still needs a traversal to commit its new height.
            invalidate()
            postOnAnimation(advanceSettledMotion)
        }
    }

    private fun rememberDraw() {
        lastDrawnHeight = lastHeight.takeIf(Float::isFinite) ?: 0f
        lastDrawnProgress = lastProgress.takeIf(Float::isFinite) ?: 0f
    }

    private fun observeDraws() {
        if (observedDraws != null) return
        if (openingMotion == null) rememberDraw()
        observedDraws = viewTreeObserver.also { it.addOnPreDrawListener(drawListener) }
    }

    private fun stopOpeningMotion() {
        refreshExtentOnControl = false
        preparedExtent = null
        removeCallbacks(advanceSettledMotion)
        removeCallbacks(expireStaleInset)
        openingMotion = null
        pendingExtent = null
        stopObservingDrawsIfIdle()
    }

    private fun stopObservingDrawsIfIdle() {
        if (openingMotion != null || pendingExtent != null) return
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
