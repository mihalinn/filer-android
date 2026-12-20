package local.filemanager

import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** 1 回の要求がこれ以下なら、読んだ結果を覚えておく。覚えておく合計はこれまで。 */
private const val CACHE_MAX_REQUEST = 1L * 1024 * 1024
private const val CACHE_MAX_TOTAL = 24L * 1024 * 1024

/**
 * 地図の部品(MapLibre)に、NAS や端末のファイルを渡すための、この端末の中だけで動く小さな HTTP サーバー。
 * MapLibre は SMB を読めないので、必要な部分(Range)だけをここで読んで返す。
 *
 * 安全のため: 127.0.0.1 でしか待たない / URL に推測できない合言葉を入れる / 登録したものしか返さない /
 * 使う画面がなくなったら止める。
 */
class GeoServer {
    /** 返すもの。size バイトのうち pos から len バイトを buf に読む(読めた数、終わりは -1)。 */
    class Entry(val size: Long, val type: String, val read: (pos: Long, buf: ByteArray, off: Int, len: Int) -> Int, val close: () -> Unit = {})

    private val token: String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val entries = ConcurrentHashMap<String, Entry>()
    private var server: ServerSocket? = null
    private var pool = Executors.newCachedThreadPool { r -> Thread(r, "geo-server").apply { isDaemon = true } }
    private var counter = 0

    val port: Int get() = server?.localPort ?: -1

    @Synchronized
    fun start() {
        if (server != null) return
        val s = ServerSocket(0, 32, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        server = s
        pool.execute {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (_: Exception) { break }
                pool.execute {
                    runLogged("GeoServer") { handle(c) }.onFailure {
                        // 画面を閉じた・MapLibre が要らなくなった要求を取り消した、ときの切れ方は、失敗として数えない
                        if (it is java.net.SocketException || it is InterruptedException || (it.message ?: "").contains("interrupted", true)) {
                            DebugMode.d("地図サーバー") { "要求が取り消された(${it.javaClass.simpleName})" }
                        } else DebugMode.error("地図サーバー", "要求の処理に失敗", it)
                    }
                    runCatching { c.close() }
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        synchronized(cache) { cache.clear(); cacheBytes = 0 }
        runCatching { server?.close() }
        server = null
        for (e in entries.values) runCatching { e.close() }
        entries.clear()
        pool.shutdownNow()
        pool = Executors.newCachedThreadPool { r -> Thread(r, "geo-server").apply { isDaemon = true } }
    }

    /** 登録して、MapLibre に渡す URL を返す。ext は URL の末尾(「.pmtiles」など。MapLibre が種類を見分けるのに使うかもしれない)。 */
    @Synchronized
    fun register(entry: Entry, ext: String): String {
        if (server == null) start()
        val name = "f${counter++}$ext"
        entries[name] = entry
        return "http://127.0.0.1:$port/$token/$name"
    }

    private fun handle(c: Socket) {
        c.soTimeout = 30_000
        val input = BufferedInputStream(c.getInputStream())
        val out = c.getOutputStream()
        val head = readHead(input) ?: return
        val lines = head.split("\r\n")
        val parts = lines[0].split(' ')
        if (parts.size < 2) return respond(out, 400, "Bad Request")
        val method = parts[0]
        if (method != "GET" && method != "HEAD") {
            DebugMode.d("地図サーバー") { "拒否(405) $method" }
            return respond(out, 405, "Method Not Allowed")
        }
        val segs = parts[1].substringBefore('?').removePrefix("/").split('/')
        if (segs.size != 2 || segs[0] != token) {
            DebugMode.d("地図サーバー") { "拒否(404) 合言葉が違う/形が違う" }
            return respond(out, 404, "Not Found")
        }
        val e = entries[segs[1]] ?: return respond(out, 404, "Not Found").also { DebugMode.d("地図サーバー") { "404 登録なし ${segs[1]}" } }
        var range: String? = null
        for (l in lines.drop(1)) if (l.startsWith("Range:", ignoreCase = true)) range = l.substring(6).trim()
        var start = 0L
        var end = e.size - 1
        var partial = false
        if (range != null && range.startsWith("bytes=")) {
            val r = range.removePrefix("bytes=").split(',')[0].trim()
            val a = r.substringBefore('-')
            val b = r.substringAfter('-', "")
            if (a.isEmpty()) {
                val n = b.toLongOrNull() ?: return respond(out, 416, "Range Not Satisfiable")
                start = maxOf(0L, e.size - n)
            } else {
                start = a.toLongOrNull() ?: return respond(out, 416, "Range Not Satisfiable")
                if (b.isNotEmpty()) end = minOf(end, b.toLongOrNull() ?: return respond(out, 416, "Range Not Satisfiable"))
            }
            if (start > end || start >= e.size) return respond(out, 416, "Range Not Satisfiable", "Content-Range: bytes */${e.size}")
            partial = true
        }
        val len = end - start + 1
        DebugMode.d("地図サーバー") { "$method ${segs[1]} Range=${range ?: "なし"} → ${if (partial) 206 else 200} ${start}-${end}/${e.size}" }
        val sb = StringBuilder()
        sb.append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
        sb.append("Content-Type: ").append(e.type).append("\r\n")
        sb.append("Accept-Ranges: bytes\r\n")
        sb.append("Content-Length: ").append(len).append("\r\n")
        if (partial) sb.append("Content-Range: bytes $start-$end/${e.size}\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        if (method == "GET" && len <= CACHE_MAX_REQUEST) {
            // 同じ範囲は何度も要求される(目次など)ので、一度読んだものは覚えておく。同時に同じものを読むときは 1 回で済ませる
            val key = "${segs[1]}|$start|$len"
            val bytes = cached(key) {
                val b = ByteArray(len.toInt())
                var got = 0
                while (got < b.size) {
                    val n = e.read(start + got, b, got, b.size - got)
                    if (n <= 0) break
                    got += n
                }
                if (got == b.size) b else b.copyOf(got)
            }
            out.write(bytes)
        } else if (method == "GET") {
            val buf = ByteArray(64 * 1024)
            var pos = start
            var left = len
            while (left > 0) {
                val n = e.read(pos, buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n <= 0) break
                out.write(buf, 0, n)
                pos += n
                left -= n
            }
        }
        out.flush()
    }

    // ---- 範囲ごとの小さな覚え(新しく使われたものを残し、合計が上限を超えたら古いものから捨てる)
    private val cache = object : LinkedHashMap<String, ByteArray>(64, 0.75f, true) {}
    private var cacheBytes = 0L
    private val locks = ConcurrentHashMap<String, Any>()

    private fun cached(key: String, load: () -> ByteArray): ByteArray {
        synchronized(cache) { cache[key]?.let { return it } }
        val lock = locks.getOrPut(key) { Any() }
        synchronized(lock) {
            synchronized(cache) { cache[key]?.let { return it } }
            val b = load()
            synchronized(cache) {
                cache[key] = b
                cacheBytes += b.size
                val it = cache.entries.iterator()
                while (cacheBytes > CACHE_MAX_TOTAL && it.hasNext()) {
                    val old = it.next()
                    if (old.key == key) continue
                    cacheBytes -= old.value.size
                    it.remove()
                }
            }
            locks.remove(key)
            return b
        }
    }

    private fun respond(out: OutputStream, code: Int, text: String, extra: String? = null) {
        val sb = StringBuilder("HTTP/1.1 $code $text\r\nContent-Length: 0\r\nConnection: close\r\n")
        if (extra != null) sb.append(extra).append("\r\n")
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    /** 要求の見出し(空行まで)を読む。長すぎるときは null。 */
    private fun readHead(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 16 * 1024) {
            val b = input.read()
            if (b < 0) return null
            sb.append(b.toChar())
            if (sb.length >= 4 && sb.endsWith("\r\n\r\n")) return sb.substring(0, sb.length - 4)
        }
        return null
    }

    companion object {
        /** ファイル 1 つ(RandomSource)を返すもの。 */
        /** 同時に何本もの要求が来るので、読み出しは 1 本ずつにする(SMB の読み取りは同時に使えない)。 */
        fun entryOf(src: RandomSource, type: String) =
            Entry(src.size, type, { pos, buf, off, len -> synchronized(src) { src.readAt(pos, buf, off, len) } }, { synchronized(src) { src.close() } })

        fun entryOf(bytes: ByteArray, type: String) = Entry(bytes.size.toLong(), type, { pos, buf, off, len ->
            if (pos >= bytes.size) -1 else { val n = minOf(len.toLong(), bytes.size - pos).toInt(); System.arraycopy(bytes, pos.toInt(), buf, off, n); n }
        })
    }
}
