package com.darkian.omnity.playback

/** Whether the app is on screen, as the shared tips code waits for it. */
object AppOnScreen {
    suspend fun awaitShown() = Unit
}
