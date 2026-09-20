package com.screenlens.answer

/**
 * Stops the app from spamming a third-party endpoint.
 *
 * Brief risk R7(b): in real-time mode a naive implementation fires a request on every frame. The
 * brief requires three gates, all implemented here:
 *  - the text must have been **stable** for a while before it counts as a new question;
 *  - each **unique text** is answered at most once (tracked by hash);
 *  - a hard **cap on outbound requests per minute**.
 *
 * A manual "answer this" action passes `requireStable = false`, because a person pressing a button
 * has already expressed the intent that the stability heuristic is trying to infer.
 */
class AnswerRequestGate(
    private val maxRequestsPerMinute: Int = 6,
    private val stableForMs: Long = 1_500L,
    private val rememberHashes: Int = 200,
) {

    sealed interface Decision {
        data object Allow : Decision
        data class Deny(val reason: String) : Decision
    }

    private val requestTimes = ArrayDeque<Long>()
    private val answeredHashes = LinkedHashSet<String>()

    private var currentHash: String? = null
    private var currentSinceMs: Long = 0L

    /** Feeds the current screen text. Returns how long this exact text has been unchanged. */
    fun observe(hash: String, nowMs: Long): Long {
        if (hash != currentHash) {
            currentHash = hash
            currentSinceMs = nowMs
        }
        return nowMs - currentSinceMs
    }

    fun tryAcquire(hash: String, nowMs: Long, requireStable: Boolean): Decision {
        if (answeredHashes.contains(hash)) {
            return Decision.Deny("This exact text has already been answered once.")
        }
        if (requireStable && observe(hash, nowMs) < stableForMs) {
            return Decision.Deny(
                "The text has not been stable for " + (stableForMs / 1000).toString() +
                    " s yet, so it is probably still changing.",
            )
        }
        prune(nowMs)
        if (requestTimes.size >= maxRequestsPerMinute) {
            return Decision.Deny(
                "Rate limit reached: at most " + maxRequestsPerMinute.toString() +
                    " answer requests per minute.",
            )
        }
        requestTimes.addLast(nowMs)
        answeredHashes.add(hash)
        while (answeredHashes.size > rememberHashes) {
            val oldest = answeredHashes.firstOrNull() ?: break
            answeredHashes.remove(oldest)
        }
        return Decision.Allow
    }

    fun reset() {
        requestTimes.clear()
        answeredHashes.clear()
        currentHash = null
        currentSinceMs = 0L
    }

    private fun prune(nowMs: Long) {
        while (requestTimes.isNotEmpty() && nowMs - requestTimes.first() > 60_000L) {
            requestTimes.removeFirst()
        }
    }
}
