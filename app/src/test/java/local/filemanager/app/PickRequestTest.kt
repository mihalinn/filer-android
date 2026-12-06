package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PickRequestTest {
    private val any = "*" + "/" + "*"
    private val images = "image" + "/" + "*"

    @Test fun anything_when_no_type_or_wildcard() {
        assertTrue(PickRequest(false, emptyList()).accepts("a.zip"))
        assertTrue(PickRequest(false, listOf(any)).accepts("a.zip"))
        assertTrue(PickRequest(true, listOf("")).accepts("a.zip"))
    }

    @Test fun image_group_matches_image_extensions_only() {
        val r = PickRequest(true, listOf(images))
        assertTrue(r.accepts("IMG_1.JPG"))
        assertTrue(r.accepts("a.heic"))
        assertTrue(r.accepts("a.webp"))
        assertFalse(r.accepts("a.mp4"))
        assertFalse(r.accepts("a.pdf"))
        assertFalse(r.accepts("noext"))
    }

    @Test fun exact_type() {
        val r = PickRequest(false, listOf("application/pdf"))
        assertTrue(r.accepts("a.pdf"))
        assertFalse(r.accepts("a.png"))
    }

    @Test fun several_types() {
        val r = PickRequest(false, listOf("application/pdf", images))
        assertTrue(r.accepts("a.pdf"))
        assertTrue(r.accepts("a.png"))
        assertFalse(r.accepts("a.mp3"))
    }

    @Test fun folder_request_is_flagged() {
        assertTrue(PickRequest.forFolder().folder)
        assertFalse(PickRequest(false, emptyList()).folder)
    }

    @Test fun safeDir_accepts_only_existing_absolute_dirs() {
        val tmp = System.getProperty("java.io.tmpdir")
        assertEquals(tmp, PickRequest.safeDir(tmp))
        assertEquals(null, PickRequest.safeDir(null))
        assertEquals(null, PickRequest.safeDir(""))
        assertEquals(null, PickRequest.safeDir("relative/dir"))
        assertEquals(null, PickRequest.safeDir("$tmp/../etc"))
        assertEquals(null, PickRequest.safeDir("/definitely/not/here/xyz"))
    }

    @Test fun of_prefers_extra_types() {
        val r = PickRequest.of(any, arrayOf("application/pdf"), true)
        assertEquals(listOf("application/pdf"), r.mimes)
        assertTrue(r.multiple)
        assertEquals(listOf(images), PickRequest.of(images, null, false).mimes)
        assertEquals(emptyList<String>(), PickRequest.of(null, emptyArray(), false).mimes)
    }
}
