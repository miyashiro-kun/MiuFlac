package com.ian.miuflac

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.File

/** Output goes to the chosen folder, or to Music/MiuFlac when none is set or it is gone. */
object Output {
    const val DEFAULT = "Music/MiuFlac"

    fun usable(ctx: Context, tree: Uri): Boolean = runCatching {
        val resolver = ctx.contentResolver
        val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        resolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission } &&
            resolver.query(dir, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
                ?.use { it.moveToFirst() } == true
    }.getOrDefault(false)

    fun create(ctx: Context, tree: Uri?, name: String, mime: String): Uri {
        val resolver = ctx.contentResolver
        val uri = if (tree != null) {
            val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            DocumentsContract.createDocument(resolver, dir, mime, name)
        } else if (Build.VERSION.SDK_INT >= 29) {
            resolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, DEFAULT)
                    put(MediaStore.MediaColumns.IS_PENDING, 1) // hidden until complete
                })
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "MiuFlac")
            check(dir.isDirectory || dir.mkdirs()) { "Tidak bisa membuat folder $DEFAULT" }
            var file = File(dir, name)
            var n = 1
            while (file.exists()) file = File(dir, "${name.substringBeforeLast('.')} (${n++}).${name.substringAfterLast('.')}")
            Uri.fromFile(file)
        }
        return uri ?: error("Tidak bisa membuat file")
    }

    fun publish(ctx: Context, uri: Uri) {
        if (Build.VERSION.SDK_INT >= 29 && uri.authority == MediaStore.AUTHORITY)
            ctx.contentResolver.update(uri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    fun delete(ctx: Context, uri: Uri) {
        runCatching {
            when {
                uri.scheme == "file" -> File(uri.path!!).delete()
                DocumentsContract.isDocumentUri(ctx, uri) -> DocumentsContract.deleteDocument(ctx.contentResolver, uri)
                else -> ctx.contentResolver.delete(uri, null, null)
            }
        }
    }
}
