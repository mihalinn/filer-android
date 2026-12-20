package local.filemanager

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class GeoServerTest {
    private val server = GeoServer()

    @After
    fun stop() = server.stop()

    private val data = ByteArray(300_000) { (it * 7 % 256).toByte() }

    private fun get(url: String, range: String? = null, method: String = "GET"): Triple<Int, ByteArray, Map<String, List<String>>> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        if (range != null) c.setRequestProperty("Range", range)
        val code = c.responseCode
        val body = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
        return Triple(code, body, c.headerFields)
    }

    @Test
    fun 全体を返す() {
        val url = server.register(GeoServer.entryOf(data, "application/octet-stream"), ".bin")
        assertTrue(url.startsWith("http://127.0.0.1:"))
        val (code, body, h) = get(url)
        assertEquals(200, code)
        assertArrayEquals(data, body)
        assertEquals("bytes", h["Accept-Ranges"]?.firstOrNull())
    }

    @Test
    fun 一部分だけ返す() {
        val url = server.register(GeoServer.entryOf(data, "application/octet-stream"), ".pmtiles")
        val (code, body, h) = get(url, "bytes=1000-1999")
        assertEquals(206, code)
        assertArrayEquals(data.copyOfRange(1000, 2000), body)
        assertEquals("bytes 1000-1999/300000", h["Content-Range"]?.firstOrNull())
        // 終わりまで・最後の N バイト・範囲が大きすぎる
        assertArrayEquals(data.copyOfRange(299_000, 300_000), get(url, "bytes=299000-").second)
        assertArrayEquals(data.copyOfRange(299_900, 300_000), get(url, "bytes=-100").second)
        assertArrayEquals(data.copyOfRange(299_990, 300_000), get(url, "bytes=299990-999999").second)
        assertArrayEquals(data.copyOfRange(0, 127), get(url, "bytes=0-126").second)
    }

    @Test
    fun 同じ範囲は読み直さない() {
        val reads = AtomicInteger()
        val entry = GeoServer.Entry(data.size.toLong(), "application/octet-stream", { pos, buf, off, len ->
            reads.incrementAndGet()
            val n = minOf(len.toLong(), data.size - pos).toInt()
            System.arraycopy(data, pos.toInt(), buf, off, n)
            n
        })
        val url = server.register(entry, ".pmtiles")
        repeat(5) { assertArrayEquals(data.copyOfRange(10, 5010), get(url, "bytes=10-5009").second) }
        assertEquals(1, reads.get())
        // 別の範囲は読む。大きい要求(1MB 超)も正しく返る
        assertArrayEquals(data.copyOfRange(100, 200), get(url, "bytes=100-199").second)
        assertEquals(2, reads.get())
        assertArrayEquals(data, get(url).second)
    }

    @Test
    fun 範囲が不正なら断る() {
        val url = server.register(GeoServer.entryOf(data, "application/octet-stream"), ".bin")
        assertEquals(416, get(url, "bytes=400000-").first)
        assertEquals(416, get(url, "bytes=500-100").first)
        assertEquals(416, get(url, "bytes=abc-def").first)
    }

    @Test
    fun HEADは中身を返さず大きさを返す() {
        val url = server.register(GeoServer.entryOf(data, "application/octet-stream"), ".bin")
        val (code, body, h) = get(url, method = "HEAD")
        assertEquals(200, code)
        assertEquals(0, body.size)
        assertEquals("300000", h["Content-Length"]?.firstOrNull())
    }

    @Test
    fun 合言葉が違う_登録がない_書き込みは断る() {
        val url = server.register(GeoServer.entryOf(data, "application/octet-stream"), ".bin")
        val port = server.port
        assertEquals(404, get("http://127.0.0.1:$port/wrongtoken/f0.bin").first)
        assertEquals(404, get(url.replace("/f0.bin", "/f99.bin")).first)
        assertEquals(404, get("http://127.0.0.1:$port/").first)
        assertEquals(405, get(url, method = "DELETE").first)
        assertEquals(405, get(url, method = "POST").first)
    }

    @Test
    fun 同時に何本来ても正しく返す() {
        val src = object : RandomSource {
            override val size: Long = data.size.toLong()
            val inUse = AtomicInteger(0)
            var overlap = false
            override fun readAt(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
                if (inUse.incrementAndGet() > 1) overlap = true
                try {
                    Thread.sleep(1)
                    if (pos >= size) return -1
                    val n = minOf(len.toLong(), size - pos).toInt()
                    System.arraycopy(data, pos.toInt(), buf, off, n)
                    return n
                } finally { inUse.decrementAndGet() }
            }
            override fun close() {}
        }
        val url = server.register(GeoServer.entryOf(src, "application/octet-stream"), ".pmtiles")
        val pool = Executors.newFixedThreadPool(8)
        val done = CountDownLatch(24)
        val bad = AtomicInteger(0)
        for (i in 0 until 24) pool.execute {
            try {
                val from = i * 10_000
                val r = get(url, "bytes=$from-${from + 9_999}")
                if (r.first != 206 || !r.second.contentEquals(data.copyOfRange(from, from + 10_000))) bad.incrementAndGet()
            } catch (e: Exception) { bad.incrementAndGet() } finally { done.countDown() }
        }
        assertTrue(done.await(60, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertEquals(0, bad.get())
        // SMB のように同時に使えない読み取りでも、1 本ずつ読む
        assertTrue("読み取りが同時に走った", !src.overlap)
    }

    @Test
    fun 止めたあとは使えない() {
        val url = server.register(GeoServer.entryOf(data, "application/octet-stream"), ".bin")
        server.stop()
        try { get(url); fail() } catch (e: java.io.IOException) { /* つながらない */ }
    }

    @Test
    fun 止めると登録したものを閉じる() {
        var closed = false
        server.register(GeoServer.Entry(10, "x", { _, _, _, _ -> -1 }, { closed = true }), ".bin")
        server.stop()
        assertTrue(closed)
    }

    @Test
    fun 登録のたびにURLが変わる() {
        val a = server.register(GeoServer.entryOf(byteArrayOf(1), "x"), ".a")
        val b = server.register(GeoServer.entryOf(byteArrayOf(2), "x"), ".a")
        assertTrue(a != b)
        assertEquals(1, get(a).second[0].toInt()); assertEquals(2, get(b).second[0].toInt())
    }
}
