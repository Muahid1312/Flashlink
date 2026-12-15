package com.flashlink.app.transfer

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap

/** Own Downloads entries on Android 10+. Keep unverified exports pending. */
internal object AutomaticDestination {
    const val ID = "flashlink:auto-downloads-v1"
    const val LABEL = "Download/FlashLink"
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 29
    fun category(name: String, mime: String): String {
        val extension = name.substringAfterLast('.',"").lowercase(java.util.Locale.ROOT)
        val type = mime.lowercase(java.util.Locale.ROOT)
        return when {
            extension in setOf("apk","apks") || type == "application/vnd.android.package-archive" -> "Apps"
            type.startsWith("image/") || extension in setOf("jpg","jpeg","png","gif","webp","heic","heif","bmp","svg") -> "Images"
            type.startsWith("video/") || extension in setOf("mp4","mkv","mov","avi","webm","3gp") -> "Videos"
            type.startsWith("audio/") || extension in setOf("mp3","wav","m4a","flac","ogg","aac","opus") -> "Music"
            type.startsWith("text/") || extension in setOf("pdf","doc","docx","xls","xlsx","ppt","pptx","txt","csv","rtf","odt","ods","epub") -> "Documents"
            else -> "Others"
        }
    }
    fun create(resolver: ContentResolver, file: FileMeta): Uri {
        check(supported)
        Protocol.validName(file.name)
        val mime = file.mime.takeIf { it.matches(Regex("[A-Za-z0-9!#$&^_.+\\-]+/[A-Za-z0-9!#$&^_.+\\-]+")) }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.name.substringAfterLast('.',"").lowercase())
            ?: "application/octet-stream"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,file.name)
            put(MediaStore.MediaColumns.MIME_TYPE,mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH,"$LABEL/${category(file.name,mime)}/")
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }
        return resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values) ?: error("Cannot create FlashLink download")
    }
    fun publish(resolver: ContentResolver, uri: Uri): Uri {
        check(resolver.update(uri,ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING,0) },null,null) == 1) { "Cannot publish verified FlashLink download" }
        return uri
    }
    fun delete(resolver: ContentResolver, uri: Uri): Boolean =
        if(uri.authority == "media") resolver.delete(uri,null,null) >= 0 else DocumentsContract.deleteDocument(resolver,uri)
}
