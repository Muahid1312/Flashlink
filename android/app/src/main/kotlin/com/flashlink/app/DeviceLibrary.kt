package com.flashlink.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.graphics.Bitmap
import android.util.Size
import java.io.ByteArrayOutputStream

/** Lists user-authorized media, accessible downloads, and visible launchable app packages. */
internal object DeviceLibrary {
    const val PAGE = 80
    fun permissions(category: String): Array<String> = when {
        category !in setOf("photos","videos","music") -> emptyArray()
        Build.VERSION.SDK_INT < 33 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        category == "music" -> arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES,Manifest.permission.READ_MEDIA_VIDEO,Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        category == "photos" -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
    }
    fun access(context: Context, category: String): String {
        val required = when {
            category !in setOf("photos","videos","music") -> return "full"
            Build.VERSION.SDK_INT < 33 -> Manifest.permission.READ_EXTERNAL_STORAGE
            category == "photos" -> Manifest.permission.READ_MEDIA_IMAGES
            category == "videos" -> Manifest.permission.READ_MEDIA_VIDEO
            else -> Manifest.permission.READ_MEDIA_AUDIO
        }
        if(context.checkSelfPermission(required) == PackageManager.PERMISSION_GRANTED) return "full"
        if(Build.VERSION.SDK_INT >= 34 && category in setOf("photos","videos") &&
            context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED) return "partial"
        return "denied"
    }
    fun visibleApps(context: Context): List<android.content.pm.ApplicationInfo> =
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
            .mapNotNull { it.activityInfo?.applicationInfo }.distinctBy { it.packageName }
            .filter { it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 }
    fun list(context: Context, category: String, offset: Int, search: String = "", sort: String = "recent"): Map<String,Any?> {
        require(category in setOf("photos","videos","music","apps","documents","other","received"))
        require(offset in 0..100000)
        require(sort in setOf("recent","name","size"))
        val needle = search.trim().take(120).lowercase(java.util.Locale.ROOT)
        fun matches(vararg values: String) = needle.isEmpty() || values.any { it.lowercase(java.util.Locale.ROOT).contains(needle) }
        val state = access(context,category)
        if(state == "denied") return mapOf("access" to state,"items" to emptyList<Any>(),"more" to false)
        if(category == "apps") {
            val pm = context.packageManager
            val entries = visibleApps(context).let { apps ->
                when(sort) {
                    "size" -> apps.sortedByDescending { app -> (listOfNotNull(app.publicSourceDir ?: app.sourceDir) + (app.splitPublicSourceDirs ?: app.splitSourceDirs ?: emptyArray()).toList()).sumOf { java.io.File(it).length() } }
                    "recent" -> apps.sortedByDescending { app -> runCatching { pm.getPackageInfo(app.packageName,0).lastUpdateTime }.getOrDefault(0L) }
                    else -> apps.sortedBy { it.loadLabel(pm).toString().lowercase(java.util.Locale.ROOT) }
                }
            }
                .mapNotNull { app ->
                    val label = app.loadLabel(pm).toString()
                    if(!matches(label,app.packageName)) return@mapNotNull null
                    val file = java.io.File(app.publicSourceDir ?: app.sourceDir)
                    if(!file.isFile || !file.canRead()) return@mapNotNull null
                    val split = !app.splitSourceDirs.isNullOrEmpty()
                    val parts = (app.splitPublicSourceDirs ?: app.splitSourceDirs ?: emptyArray()).map { java.io.File(it) }
                    if(split && (parts.any { !it.isFile || !it.canRead() } || parts.fold(file.length()) { total, part -> total + part.length() } > ApkBundle.MAX_BYTES)) return@mapNotNull null
                    val revision = if(split) runCatching { pm.getPackageInfo(app.packageName,0).lastUpdateTime }.getOrNull() ?: return@mapNotNull null else null
                    mapOf("uri" to ApkSourceProvider.uri(context,app.packageName,revision).toString(),
                        "name" to "${app.packageName}.${if(split) "apks" else "apk"}",
                        "label" to (label + if(split) " · APK set" else ""),"bytes" to if(split) null else file.length(),
                        "mimeType" to if(split) "application/zip" else "application/vnd.android.package-archive")
                }
            return mapOf("access" to state,"items" to entries.drop(offset).take(PAGE),"more" to (entries.size > offset+PAGE))
        }
        val collection = when(category) {
            "photos" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            "videos" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            "music" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            else -> if(Build.VERSION.SDK_INT >= 29) MediaStore.Downloads.EXTERNAL_CONTENT_URI else
                return mapOf("access" to state,"items" to emptyList<Any>(),"more" to false)
        }
        val columns = arrayOf(android.provider.BaseColumns._ID,MediaStore.MediaColumns.DISPLAY_NAME,MediaStore.MediaColumns.SIZE,MediaStore.MediaColumns.MIME_TYPE)
        val items = mutableListOf<Map<String,Any?>>()
        var eligible = 0
        val selection = if(Build.VERSION.SDK_INT >= 29) "${MediaStore.MediaColumns.IS_PENDING}=0" +
            if(category == "received") " AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" else "" else null
        val args = if(category == "received" && Build.VERSION.SDK_INT >= 29) arrayOf("Download/FlashLink/%") else null
        val order = when(sort) {
            "name" -> "${MediaStore.MediaColumns.DISPLAY_NAME} COLLATE NOCASE ASC"
            "size" -> "${MediaStore.MediaColumns.SIZE} DESC"
            else -> "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        }
        context.contentResolver.query(collection,columns,selection,args,"$order, ${android.provider.BaseColumns._ID} DESC")?.use { cursor ->
            while(cursor.moveToNext()) {
                val name = cursor.getString(1) ?: continue
                if(!matches(name)) continue
                val mime = cursor.getString(3) ?: "application/octet-stream"
                val kind = com.flashlink.app.transfer.AutomaticDestination.category(name,mime)
                if(category == "documents" && kind != "Documents" || category == "other" && kind !in setOf("Others","Apps")) continue
                if(eligible++ < offset) continue
                items.add(mapOf("uri" to ContentUris.withAppendedId(collection,cursor.getLong(0)).toString(),
                    "name" to name,"bytes" to if(cursor.isNull(2)) null else cursor.getLong(2).takeIf { it >= 0 },"mimeType" to mime))
                if(items.size > PAGE) break
            }
        }
        return mapOf("access" to state,"items" to items.take(PAGE),"more" to (items.size > PAGE))
    }
    fun thumbnail(context: Context, value: String): ByteArray? {
        val uri = Uri.parse(value)
        if(uri.scheme != "content") return null
        val bitmap = if(uri.authority == "${context.packageName}.apk-source") {
            val packageName = if(uri.pathSegments.size == 3 && uri.pathSegments[0] == "bundle") uri.pathSegments[1] else uri.lastPathSegment
            val info = visibleApps(context).firstOrNull { it.packageName == packageName } ?: return null
            val drawable = info.loadIcon(context.packageManager)
            Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888).also {
                drawable.setBounds(0,0,96,96); drawable.draw(android.graphics.Canvas(it))
            }
        } else {
            if(uri.authority != "media" || Build.VERSION.SDK_INT < 29) return null
            context.contentResolver.loadThumbnail(uri,Size(160,160),null)
        }
        return try { ByteArrayOutputStream().use { output -> bitmap.compress(Bitmap.CompressFormat.PNG,90,output); output.toByteArray() } }
        finally { bitmap.recycle() }
    }
}
