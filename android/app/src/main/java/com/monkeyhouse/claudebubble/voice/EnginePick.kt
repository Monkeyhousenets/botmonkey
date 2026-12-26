package com.monkeyhouse.claudebubble.voice

/**
 * Which speech engine writes the user's words ([active]) and which one he picked that isn't on the phone yet
 * ([pending]). 0.6.2: picking an engine that still has to download no longer turns speech off; the
 * engine on the phone keeps writing until the new one is downloaded, then the switch happens by itself,
 * never in the middle of listening. With no engine on the phone yet a pick switches at once (as in 0.6.1).
 * No Android imports, so EnginePickTest can drive it.
 */
class EnginePick(active: String, pending: String? = null) {
    @Volatile var active = active
        private set
    @Volatile var pending = pending
        private set
    /** The pending engine is on the phone and only waits for listening to end. */
    private var ready = false
    private var listening = 0

    enum class Result { SWITCHED, PENDING, CANCELLED, NOTHING }

    /** the user tapped engine [id]. [onPhone] says whether an engine's model is downloaded. */
    @Synchronized fun pick(id: String, onPhone: (String) -> Boolean): Result = when {
        id == active -> if (pending != null) { clear(); Result.CANCELLED } else Result.NOTHING
        // Nothing works yet, so nothing to keep: switch at once, as before 0.6.2.
        !onPhone(active) -> { active = id; clear(); Result.SWITCHED }
        onPhone(id) -> { pending = id; ready = true; if (switchIfReady()) Result.SWITCHED else Result.PENDING }
        else -> { pending = id; ready = false; Result.PENDING }
    }

    /** [id] finished downloading. True when that made it the active engine. */
    @Synchronized fun downloaded(id: String): Boolean {
        if (id != pending) return false
        ready = true
        return switchIfReady()
    }

    /** [id]'s download failed: the working engine stays, and the row offers a new try. */
    @Synchronized fun failed(id: String) { if (id == pending) clear() }

    @Synchronized fun listenStarted() { listening++ }

    /** Listening ended. True when a switch that was waiting for it happened. */
    @Synchronized fun listenEnded(): Boolean {
        if (listening > 0) listening--
        return switchIfReady()
    }

    private fun switchIfReady(): Boolean {
        val p = pending
        if (!ready || p == null || listening > 0) return false
        active = p
        clear()
        return true
    }

    private fun clear() { pending = null; ready = false }
}
