package com.darkian.omnity.data.local

import com.darkian.omnity.data.lyrics.Lyrics

/** Desktop builds have no Android local-file metadata store. */
object LocalMetadataStore {
    fun lyrics(videoId: String, durationMs: Long): Lyrics? = null
}
