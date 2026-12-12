package com.aidj.ytm.playback.voice

/** Runs best-effort cleanup / platform calls whose failure is irrelevant (released players, effects, etc.). */
internal inline fun quietly(block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
    }
}
