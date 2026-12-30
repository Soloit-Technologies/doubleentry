package com.soloit.doubleentry.platform

/**
 * Runs [block] where a failure must not stop the caller, such as refreshing a list after the
 * change itself went through. The failure is logged; [what] says what was attempted.
 */
inline fun bestEffort(what: String, block: () -> Unit) {
    runCatching(block).onFailure { Log.w("BestEffort", "Failed to $what", it) }
}
