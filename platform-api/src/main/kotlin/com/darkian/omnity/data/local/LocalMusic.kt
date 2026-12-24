package com.darkian.omnity.data.local

/** The phone's music files, as the shared code asks about them: only the id prefix. */
object LocalMusic {
    const val PREFIX = "local:"

    fun isLocal(videoId: String): Boolean = videoId.startsWith(PREFIX)
}
