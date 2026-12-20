package local.filemanager

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStreamWriter
import java.security.MessageDigest

/** 地図の画面が使う、読み込み済みのもの。 */
internal class MapModel(
    val title: String,
    val doc: GeoDoc?,
    val stats: List<GeoTrackStats>,
    /** 開いたファイル自身が PMTiles・MBTiles のとき、その背景 */
    val own: BaseMap?,
    /** 既定の背景(重ね描きのファイルを開いたときだけ) */
    val saved: BaseMap?,
    val savedName: String?,
    val overlayUrl: String?,
    val bounds: GeoBounds?,
    val notes: List<String>,
    /** 開いたファイルが PMTiles・MBTiles(「既定の背景にする」を出せる) */
    val isTiles: Boolean,
)

internal sealed interface MapLoad {
    data object Busy : MapLoad
    class Ok(val model: MapModel) : MapLoad
    class Fail(override val message: String) : MapLoad, LoadFailure
}

/** 既定の背景(PMTiles・MBTiles)の覚え。場所とファイル名だけ。 */
internal object MapPrefs {
    class Saved(val fsId: String, val path: String, val name: String)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("fm", Context.MODE_PRIVATE)

    fun get(ctx: Context): Saved? {
        val p = prefs(ctx)
        val fs = p.getString("mapBaseFs", null) ?: return null
        val path = p.getString("mapBasePath", null) ?: return null
        return Saved(fs, path, p.getString("mapBaseName", null) ?: path.substringAfterLast('/'))
    }

    fun set(ctx: Context, fsId: String, item: FileItem) {
        prefs(ctx).edit().putString("mapBaseFs", fsId).putString("mapBasePath", item.path).putString("mapBaseName", item.name).apply()
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove("mapBaseFs").remove("mapBasePath").remove("mapBaseName").apply()
    }
}

private fun isTilesName(name: String) = FileOps.extensionOf(name).let { it == "pmtiles" || it == "mbtiles" }

/** 読み込み(読み取りの作業用スレッドで呼ぶ)。 */
internal fun loadMap(ctx: Context, vm: FmViewModel, fs: Fs, item: FileItem, server: GeoServer): MapLoad = try {
    DebugMode.d("地図") { "読み込み開始 ${item.name} ${item.size}バイト fs=${fs.id}" }
    if (isTilesName(item.name)) {
        val base = openTiles(ctx, fs, item.path, item.size, item.modified, server)
        DebugMode.d("地図") { "タイル情報 ${base.info.format} ${base.info.schema} z${base.info.minZoom}-${base.info.maxZoom} 層=${base.info.layers} 範囲=${base.info.bounds?.toList()} 中心=${base.info.center?.toList()}" }
        val b = base.info.bounds
        MapLoad.Ok(
            MapModel(
                item.name, null, emptyList(), base, null, null, null,
                b?.let { GeoBounds(it[0], it[1], it[2], it[3]) }, emptyList(), true,
            ),
        )
    } else {
        val doc = DebugMode.timed("地図", { "解析 ${item.name}" }, { "地物 ${it.features.size} 個 点 ${it.pointCount}" }) { GeoRead.read(item.name, { fs.open(item.path) }, item.size) }
        if (doc.features.isEmpty()) throw OpException(Txt(R.string.geo_empty))
        val bytes = ByteArrayOutputStream()
        BufferedWriter(OutputStreamWriter(bytes, Charsets.UTF_8), 64 * 1024).use { GeoJsonOut.write(doc, it) }
        val url = server.register(GeoServer.entryOf(bytes.toByteArray(), "application/geo+json"), ".geojson")
        DebugMode.d("地図") { "重ねるデータ GeoJSON ${bytes.size()}バイト を端末内サーバーに登録" }
        val notes = ArrayList(doc.notes)
        // 既定の背景があれば開く(開けなければ、背景なしで続ける)
        var saved: BaseMap? = null
        var savedName: String? = null
        MapPrefs.get(ctx)?.let { s ->
            try {
                val sfs = vm.fsOf(s.fsId)
                val st = sfs.stat(s.path) ?: throw OpException(Txt(R.string.geo_bg_unavailable))
                saved = openTiles(ctx, sfs, s.path, st.size, st.modified, server)
                savedName = s.name
                DebugMode.d("地図") { "既定の背景を開いた $savedName ${saved?.info?.schema}" }
            } catch (e: Exception) {
                DebugMode.error("地図", "既定の背景を開けなかった", e)
                notes.add(Txt(R.string.geo_bg_unavailable))
            }
        }
        MapLoad.Ok(MapModel(doc.title ?: item.name, doc, GeoStats.tracks(doc), null, saved, savedName, url, GeoMath.bounds(doc), notes, false))
    }
} catch (e: OpException) {
    DebugMode.error("地図", "読み込み失敗(${item.name})", e)
    MapLoad.Fail(e.message ?: Txt(R.string.geo_unknown_format))
} catch (e: OutOfMemoryError) {
    DebugMode.error("地図", "メモリ不足(${item.name})", e)
    MapLoad.Fail(Txt(R.string.geo_too_big))
} catch (e: Exception) {
    DebugMode.error("地図", "読み込み失敗(${item.name})", e)
    MapLoad.Fail(e.message ?: Txt(R.string.geo_unknown_format))
}

/** PMTiles・MBTiles を、MapLibre が読める形にして渡す。 */
internal fun openTiles(ctx: Context, fs: Fs, path: String, size: Long, modified: Long, server: GeoServer): BaseMap {
    return if (FileOps.extensionOf(path) == "pmtiles") {
        val src: RandomSource = openSource(fs, path) ?: throw OpException(Txt(R.string.geo_no_random))
        val info = try { Pmtiles.info(src) } catch (e: Exception) { src.close(); throw e }
        BaseMap("pmtiles://" + server.register(GeoServer.entryOf(src, "application/octet-stream"), ".pmtiles"), info)
    } else {
        val file = if (fs.isLocal) File(path) else cacheCopy(ctx, fs, path, size, modified)
        DebugMode.d("地図") { "MBTiles を開く ${file.path} ${file.length()}バイト" }
        BaseMap("mbtiles://" + MapStyle.encodePath(file.path), readMbtiles(file))
    }
}

/** NAS の MBTiles は SQLite なので、端末に写してから開く(同じものは写し直さない)。 */
private fun cacheCopy(ctx: Context, fs: Fs, path: String, size: Long, modified: Long): File {
    val dir = File(ctx.cacheDir, "geo").apply { mkdirs() }
    val key = MessageDigest.getInstance("SHA-1").digest("${fs.id}|$path|$size|$modified".toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
    val f = File(dir, "$key.mbtiles")
    if (f.exists() && f.length() == size) return f
    val tmp = File(dir, "$key.part")
    fs.open(path).use { i -> tmp.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
    if (!tmp.renameTo(f)) throw OpException(Txt(R.string.geo_mbtiles_open))
    return f
}

private fun readMbtiles(f: File): TileInfo {
    val db = try {
        SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY)
    } catch (e: Exception) {
        throw OpException(Txt(R.string.geo_mbtiles_open))
    }
    db.use {
        val meta = LinkedHashMap<String, String>()
        it.rawQuery("SELECT name, value FROM metadata", null).use { c ->
            while (c.moveToNext()) {
                val k = c.getString(0) ?: continue
                meta[k] = c.getString(1) ?: ""
            }
        }
        var minZ: Int? = null
        var maxZ: Int? = null
        if (meta["minzoom"] == null || meta["maxzoom"] == null) {
            runLogged("MapLoad") {
                it.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", null).use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) { minZ = c.getInt(0); maxZ = c.getInt(1) }
                }
            }
        }
        return Mbtiles.info(meta, minZ, maxZ)
    }
}
