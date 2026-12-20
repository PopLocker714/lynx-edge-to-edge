package dev.lynxlab.edgetoedge

import android.os.IBinder
import android.os.SystemClock
import android.util.Size
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.RequiresApi
import com.lynx.tasm.utils.ContextUtils
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** A window-server snapshot can be newer than the bounds frozen by a running IME animation. */
@RequiresApi(35)
internal class ImeExtentQuery private constructor(
    private val token: IBinder,
    private val frame: Size,
) {
    val startedAt = SystemClock.uptimeMillis()

    @Volatile
    private var measured = PENDING

    val ready: Boolean get() = measured != PENDING

    fun blocksReopen(view: View): Boolean =
        when (measured) {
            PENDING, HIDDEN -> isCurrent(view)
            else -> false
        }

    private fun isCurrent(view: View): Boolean {
        if (!view.isShown || view.windowToken !== token) return false
        val root = view.rootView
        return root.hasWindowFocus() && root.width == frame.width && root.height == frame.height &&
            SystemClock.uptimeMillis() - startedAt < MAX_QUERY_AGE_MS
    }

    /** Never block layout, or reuse a measurement across windows, resizes or floating keyboards. */
    fun largerExtent(
        view: View,
        insets: WindowInsets,
        upper: Int,
    ): Int? {
        val hint = measured
        if (upper <= 0 || hint <= upper || !isCurrent(view)) return null
        return hint.takeIf { dockedBottom(insets) == upper }
    }

    private fun dockedBottom(insets: WindowInsets): Int {
        val ime = WindowInsets.Type.ime()
        if (insets.frame != frame) return 0
        if (!insets.isVisible(ime)) return HIDDEN
        val bottom = insets.getInsets(ime).bottom
        val rect = insets.getBoundingRects(ime).singleOrNull() ?: return 0
        return if (rect.left == 0 && rect.right == frame.width && rect.bottom == frame.height &&
            rect.height() == bottom
        ) {
            bottom
        } else {
            0
        }
    }

    companion object {
        private const val PENDING = -1
        private const val HIDDEN = -2
        private const val MAX_QUERY_AGE_MS = 80L

        // Both prepare and start can run before a worker has picked up the first request.
        private val executor = ThreadPoolExecutor(0, 1, 1L, TimeUnit.SECONDS, ArrayBlockingQueue(2))

        fun start(view: View): ImeExtentQuery? {
            if (!view.isShown) return null
            val activity = ContextUtils.getActivity(view.context) ?: return null
            val root = view.rootView
            if (activity.window.decorView !== root || !root.hasWindowFocus()) return null
            val token = view.windowToken ?: return null
            val frame = view.rootWindowInsets?.frame ?: return null
            if (root.width != frame.width || root.height != frame.height) return null
            val query = ImeExtentQuery(token, frame)
            val manager = activity.windowManager
            try {
                executor.execute {
                    query.measured =
                        try {
                            query.dockedBottom(manager.currentWindowMetrics.windowInsets)
                        } catch (_: WindowManager.InvalidDisplayException) {
                            0
                        }
                }
            } catch (_: RejectedExecutionException) {
                // A competing window has already queued a read. Follow the platform insets.
                return null
            }
            return query
        }
    }
}
