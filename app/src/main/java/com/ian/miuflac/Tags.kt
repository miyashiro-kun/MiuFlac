package com.ian.miuflac

import android.content.Context
import android.media.MediaMetadataRetriever as M
import android.net.Uri

/** Reads the common tags and cover art. Returns empty tags if the file cannot be parsed. */
fun readTags(ctx: Context, uri: Uri): Tags {
    val r = M()
    return try {
        r.setDataSource(ctx, uri)
        val keys = listOf(
            "TITLE" to M.METADATA_KEY_TITLE, "ARTIST" to M.METADATA_KEY_ARTIST,
            "ALBUM" to M.METADATA_KEY_ALBUM, "ALBUMARTIST" to M.METADATA_KEY_ALBUMARTIST,
            "TRACKNUMBER" to M.METADATA_KEY_CD_TRACK_NUMBER, "DISCNUMBER" to M.METADATA_KEY_DISC_NUMBER,
            "DATE" to M.METADATA_KEY_YEAR, "GENRE" to M.METADATA_KEY_GENRE,
            "COMPOSER" to M.METADATA_KEY_COMPOSER,
        )
        val fields = keys.mapNotNull { (name, key) ->
            r.extractMetadata(key)?.takeIf { it.isNotBlank() }?.let { name to it }
        }
        Tags(fields, r.embeddedPicture)
    } catch (e: Exception) {
        Tags(emptyList(), null)
    } finally {
        r.release()
    }
}
