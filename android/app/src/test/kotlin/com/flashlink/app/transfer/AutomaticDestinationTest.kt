package com.flashlink.app.transfer
import org.junit.Assert.assertEquals
import org.junit.Test
class AutomaticDestinationTest {
    @Test fun routesCommonTypesAndExtensions() {
        assertEquals("Images",AutomaticDestination.category("Photo.JPG","application/octet-stream"))
        assertEquals("Videos",AutomaticDestination.category("movie.mp4","video/mp4"))
        assertEquals("Music",AutomaticDestination.category("song.mp3","audio/mpeg"))
        assertEquals("Apps",AutomaticDestination.category("app.apk","application/octet-stream"))
        assertEquals("Apps",AutomaticDestination.category("app.apks","application/zip"))
        assertEquals("Documents",AutomaticDestination.category("report.pdf","application/pdf"))
        assertEquals("Others",AutomaticDestination.category("archive.zip","application/zip"))
    }
}
