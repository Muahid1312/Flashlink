package com.flashlink.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** Non-exported, read-only provider: visible user-installed APKs and complete
 * split APK archives. No arbitrary filesystem paths or private application data.
 */
class ApkSourceProvider : ContentProvider() {
    override fun onCreate() = true
    private data class Source(val name: String,val base: File,val splits: List<File>,val cached: File?)
    private fun source(uri: Uri): Source {
        val ctx = context ?: throw FileNotFoundException()
        if(uri.authority != "${ctx.packageName}.apk-source") throw FileNotFoundException()
        val segments = uri.pathSegments
        val bundle = segments.size == 3 && segments[0] == "bundle"
        if(!bundle && segments.size != 1) throw FileNotFoundException()
        val name = if(bundle) segments[1] else segments[0]
        if(!name.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) throw FileNotFoundException()
        val app = DeviceLibrary.visibleApps(ctx).firstOrNull { it.packageName == name } ?: throw FileNotFoundException()
        val base = File(app.publicSourceDir ?: app.sourceDir)
        if(!base.isFile || !base.canRead()) throw FileNotFoundException()
        val splits = (app.splitPublicSourceDirs ?: app.splitSourceDirs ?: emptyArray()).map { File(it) }
        if(bundle != splits.isNotEmpty() || splits.any { !it.isFile || !it.canRead() }) throw FileNotFoundException("Application package changed; select it again")
        val revision = if(bundle) segments[2].toLongOrNull()?.takeIf { it >= 0 } ?: throw FileNotFoundException() else null
        if(revision != null && ctx.packageManager.getPackageInfo(name,0).lastUpdateTime != revision) throw FileNotFoundException("Application changed; select it again")
        val cached = revision?.let { File(ctx.cacheDir,"apk-bundles/$name-$it.apks") }
        return Source(name + if(bundle) ".apks" else ".apk",base,splits,cached)
    }
    override fun getType(uri: Uri): String = if(uri.pathSegments.size == 3 && uri.pathSegments[0] == "bundle") "application/zip" else "application/vnd.android.package-archive"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val source = source(uri)
        val cols = projection?.map { it }?.toTypedArray() ?: arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
        return MatrixCursor(cols).apply { addRow(cols.map { when(it) {
            OpenableColumns.DISPLAY_NAME -> source.name
            OpenableColumns.SIZE -> if(source.cached == null) source.base.length() else source.cached.takeIf { file -> file.isFile }?.length()
            else -> null
        } }) }
    }
    private fun materialize(uri: Uri, selected: Source): File {
        val target = selected.cached ?: return selected.base
        synchronized(bundleLock) {
            if(target.isFile && target.length() > 0) return target
            val directory = target.parentFile!!
            check(directory.isDirectory || directory.mkdirs()) { "Cannot create APK staging directory" }
            val total = (listOf(selected.base) + selected.splits).fold(0L) { n,f -> Math.addExact(n,f.length()) }
            check(total in 1..ApkBundle.MAX_BYTES && StatFs(directory.path).availableBytes > total + 16_777_216L) { "Not enough space for complete APK set" }
            val cachedBytes = directory.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
            check(cachedBytes <= 2_000_000_000L - total) { "APK staging cache is full; clear FlashLink cache in Android settings" }
            val temporary = File.createTempFile("bundle-",".partial",directory)
            try {
                ApkBundle.write(temporary,selected.base,selected.splits)
                source(uri)
                check(temporary.renameTo(target)) { "Cannot finalize APK set" }
            } finally { temporary.delete() }
            return target
        }
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if(mode != "r") throw FileNotFoundException("Read only")
        val selected = source(uri)
        return ParcelFileDescriptor.open(materialize(uri,selected),ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    companion object {
        private val bundleLock = Any()
        fun uri(context: Context, name: String, revision: Long? = null): Uri =
            Uri.Builder().scheme("content").authority("${context.packageName}.apk-source").apply {
                if(revision != null) appendPath("bundle")
                appendPath(name)
                if(revision != null) appendPath(revision.toString())
            }.build()
    }
}
