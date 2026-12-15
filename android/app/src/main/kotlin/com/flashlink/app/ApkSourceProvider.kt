package com.flashlink.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** Non-exported, read-only provider: only visible user-installed standalone APKs.
 * Uses a package identifier rather than arbitrary filesystem paths.
 */
class ApkSourceProvider : ContentProvider() {
    override fun onCreate() = true
    private fun appFile(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException()
        if(uri.authority != "${ctx.packageName}.apk-source" || uri.pathSegments.size != 1) throw FileNotFoundException()
        val app = DeviceLibrary.visibleApps(ctx).firstOrNull { it.packageName == uri.lastPathSegment } ?: throw FileNotFoundException()
        if(!app.splitSourceDirs.isNullOrEmpty()) throw FileNotFoundException("Split APK is not shareable as one file")
        return File(app.publicSourceDir ?: app.sourceDir).also { if(!it.isFile || !it.canRead()) throw FileNotFoundException() }
    }
    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val file = appFile(uri)
        val cols = projection?.map { it }?.toTypedArray() ?: arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
        return MatrixCursor(cols).apply { addRow(cols.map { when(it) {
            OpenableColumns.DISPLAY_NAME -> "${uri.lastPathSegment}.apk"
            OpenableColumns.SIZE -> file.length()
            else -> null
        } }) }
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if(mode != "r") throw FileNotFoundException("Read only")
        return ParcelFileDescriptor.open(appFile(uri),ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    companion object {
        fun uri(context: Context, name: String): Uri = Uri.Builder().scheme("content").authority("${context.packageName}.apk-source").appendPath(name).build()
    }
}
