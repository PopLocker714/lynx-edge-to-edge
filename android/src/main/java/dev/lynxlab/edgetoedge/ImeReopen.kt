package dev.lynxlab.edgetoedge

/**
 * A cancelled hide can be followed by two shows. The first can send rising insets even
 * after its window has been withdrawn. Never infer IME visibility from bar control alone.
 */
internal class ImeReopen {
    private enum class State { IDLE, HIDING, WAITING_FOR_CONTROL, REOPENING, WITHDRAWN }

    private var state = State.IDLE
    private var controlsNavigation: Boolean? = null
    private var interruptedHide = false

    val waitingForControl: Boolean get() = state == State.WAITING_FOR_CONTROL
    val tracking: Boolean get() = waitingForControl || state == State.REOPENING

    fun controlsChanged(navigation: Boolean?) {
        controlsNavigation = navigation
    }

    fun prepare(replacing: Boolean) {
        interruptedHide = replacing && (state == State.HIDING || state == State.WITHDRAWN)
        state = State.IDLE
    }

    fun start(
        target: Int?,
        upper: Int,
    ) {
        // Only use the signal if this hide actually returned navigation control to the app.
        state =
            when {
                target == 0 && upper > 0 && controlsNavigation == false -> State.HIDING
                interruptedHide && upper > 0 && target == upper ->
                    if (controlsNavigation == true) State.WAITING_FOR_CONTROL else State.REOPENING
                else -> State.IDLE
            }
    }

    /** True if a provisional progress callback must be rolled back before this layout. */
    fun apply(bottom: Int): Boolean {
        // The IME may regain control one callback before a zero target withdraws the show.
        if (bottom != 0 || !tracking) return false
        state = State.WITHDRAWN
        return true
    }

    fun acceptsFrame(grantPendingOrHidden: Boolean = false): Boolean {
        if (waitingForControl) {
            if (controlsNavigation == true) return false
            if (controlsNavigation == false && grantPendingOrHidden) return false
            state = State.REOPENING
        }
        return state != State.WITHDRAWN
    }

    fun reset() {
        prepare(false)
        controlsNavigation = null
    }
}
