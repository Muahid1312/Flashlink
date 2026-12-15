package com.flashlink.app.transfer

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36],manifest=Config.NONE)
class AutomaticDestinationProviderTest {
    private class RecordingProvider : ContentProvider() {
        var inserted: ContentValues? = null
        var updated: ContentValues? = null
        var deleted = false
        val row = Uri.parse("content://media/external/downloads/17")
        override fun onCreate() = true
        override fun query(uri: Uri,projection: Array<out String>?,selection: String?,selectionArgs: Array<out String>?,sortOrder: String?): Cursor? = null
        override fun getType(uri: Uri): String? = "image/jpeg"
        override fun insert(uri: Uri,values: ContentValues?): Uri {
            check(uri == MediaStore.Downloads.EXTERNAL_CONTENT_URI)
            inserted = ContentValues(values); return row
        }
        override fun update(uri: Uri,values: ContentValues?,selection: String?,selectionArgs: Array<out String>?): Int {
            check(uri == row); updated = ContentValues(values); return 1
        }
        override fun delete(uri: Uri,selection: String?,selectionArgs: Array<out String>?): Int {
            check(uri == row); deleted = true; return 1
        }
    }
    @Test fun categoryExportRemainsPendingUntilExplicitPublication() {
        val context = RuntimeEnvironment.getApplication()
        val provider = RecordingProvider()
        provider.attachInfo(context,ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media",provider)
        val file = FileMeta(Protocol.id(),"photo.jpg",3,"image/jpeg",ByteArray(32))
        val uri = AutomaticDestination.create(context.contentResolver,file)
        assertEquals(provider.row,uri)
        assertEquals("photo.jpg",provider.inserted!!.getAsString(MediaStore.MediaColumns.DISPLAY_NAME))
        assertEquals("Download/FlashLink/Images/",provider.inserted!!.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals(1,provider.inserted!!.getAsInteger(MediaStore.MediaColumns.IS_PENDING).toInt())
        assertNull(provider.updated)
        assertEquals(uri,AutomaticDestination.publish(context.contentResolver,uri))
        assertEquals(0,provider.updated!!.getAsInteger(MediaStore.MediaColumns.IS_PENDING).toInt())
        assertTrue(AutomaticDestination.delete(context.contentResolver,uri))
        assertTrue(provider.deleted)
    }
}
