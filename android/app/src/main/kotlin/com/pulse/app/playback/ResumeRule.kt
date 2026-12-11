package com.pulse.app.playback

/**
 * Decides when to resume music that another app (a video, a call) silenced for good: once nothing else has
 * been playing for [quietTicks] checks in a row, and never after a manual pause or after [maxWaitMs].
 */
class ResumeRule(private val quietTicks: Int = 2, private val maxWaitMs: Long = 2 * 60 * 60 * 1000L) {
    private var since = -1L
    private var quiet = 0

    val waiting get() = since >= 0

    fun pausedByAnotherApp(now: Long) {
        since = now
        quiet = 0
    }

    fun cancel() {
        since = -1L
        quiet = 0
    }

    /** True once, at the moment the music should start again. */
    fun shouldResume(now: Long, anotherAppPlaying: Boolean, inCall: Boolean, enabled: Boolean): Boolean {
        if (!waiting) return false
        if (!enabled || now - since > maxWaitMs) {
            cancel()
            return false
        }
        if (anotherAppPlaying || inCall) {
            quiet = 0
            return false
        }
        if (++quiet < quietTicks) return false
        cancel()
        return true
    }
}
