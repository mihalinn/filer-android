package local.filemanager

import java.util.Locale

/**
 * 地図のファイル(GPX・KML・GeoJSON・TCX)を、形式に関係なく同じ形で持つ。Android に依存しない。
 * 座標は WGS84(経度, 緯度)。
 */
class Coords(
    /** 経度, 緯度 を交互に並べたもの */
    val xy: DoubleArray,
    /** 標高(m)。無ければ null。あるときは点の数と同じ長さで、無い点は NaN */
    val ele: DoubleArray? = null,
    /** 時刻(ミリ秒)。無ければ null。あるときは点の数と同じ長さで、無い点は -1 */
    val time: LongArray? = null,
) {
    val size: Int get() = xy.size / 2
    fun lon(i: Int) = xy[2 * i]
    fun lat(i: Int) = xy[2 * i + 1]

    class Builder {
        private var xy = DoubleArray(16)
        private var ele = DoubleArray(16)
        private var time = LongArray(16)
        private var n = 0
        private var hasEle = false
        private var hasTime = false
        val size: Int get() = n

        fun add(lon: Double, lat: Double, e: Double = Double.NaN, t: Long = -1L) {
            if (n * 2 + 2 > xy.size) {
                xy = xy.copyOf(xy.size * 2)
                ele = ele.copyOf(ele.size * 2)
                time = time.copyOf(time.size * 2)
            }
            xy[2 * n] = lon
            xy[2 * n + 1] = lat
            ele[n] = e
            time[n] = t
            if (!e.isNaN()) hasEle = true
            if (t >= 0) hasTime = true
            n++
        }

        /** 直前の点の標高・時刻を、あとから入れる(GPX の入れ子の要素用)。 */
        fun setLastEle(e: Double) {
            if (n > 0 && !e.isNaN()) { ele[n - 1] = e; hasEle = true }
        }

        fun setLastTime(t: Long) {
            if (n > 0 && t >= 0) { time[n - 1] = t; hasTime = true }
        }

        fun build() = Coords(xy.copyOf(n * 2), if (hasEle) ele.copyOf(n) else null, if (hasTime) time.copyOf(n) else null)
    }
}

/** 形(点・線・面)。 */
sealed interface GeoShape {
    class Point(val lon: Double, val lat: Double, val ele: Double = Double.NaN) : GeoShape

    class Line(val coords: Coords) : GeoShape

    /** rings[0] が外側、あとは穴。 */
    class Polygon(val rings: List<Coords>) : GeoShape
}

enum class GeoKind { TRACK, ROUTE, WAYPOINT, SHAPE }

class GeoFeature(
    val name: String?,
    val desc: String?,
    val kind: GeoKind,
    val geoms: List<GeoShape>,
    /** "#rrggbb"。無ければ配色は地図の画面が決める */
    val color: String? = null,
    /** KML のフォルダなど、どこに入っていたか */
    val folder: String? = null,
    /** ファイルにあった追加の情報(名前: 値)。タップしたときに出す */
    val props: Map<String, String> = emptyMap(),
)

class GeoDoc(
    val title: String?,
    val features: List<GeoFeature>,
    /** 読めなかった・使えなかったものの説明(利用者に見せる) */
    val notes: List<String> = emptyList(),
) {
    val pointCount: Int by lazy {
        var n = 0
        for (f in features) for (g in f.geoms) n += when (g) {
            is GeoShape.Point -> 1
            is GeoShape.Line -> g.coords.size
            is GeoShape.Polygon -> g.rings.sumOf { it.size }
        }
        n
    }
}

/** 緯度経度の範囲。 */
class GeoBounds(val west: Double, val south: Double, val east: Double, val north: Double) {
    val centerLon: Double get() = (west + east) / 2
    val centerLat: Double get() = (south + north) / 2
}

object GeoMath {
    private const val R = 6_371_008.8

    /** 2 点の距離(m)。大円(ハーバーサイン)。 */
    fun distance(lon1: Double, lat1: Double, lon2: Double, lat2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2)
        return 2 * R * Math.asin(Math.sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun length(c: Coords): Double {
        var d = 0.0
        for (i in 1 until c.size) d += distance(c.lon(i - 1), c.lat(i - 1), c.lon(i), c.lat(i))
        return d
    }

    /**
     * 登りと下りの合計(m)。GPS の標高は細かく揺れるので、[threshold] m 以上動いたときだけ数える。
     * 戻り値は (登り, 下り)。標高が無ければ null。
     */
    fun climb(c: Coords, threshold: Double = 3.0): Pair<Double, Double>? {
        val e = c.ele ?: return null
        var base = Double.NaN
        var up = 0.0
        var down = 0.0
        for (v in e) {
            if (v.isNaN()) continue
            if (base.isNaN()) { base = v; continue }
            val d = v - base
            if (d >= threshold) { up += d; base = v } else if (d <= -threshold) { down += -d; base = v }
        }
        return if (base.isNaN()) null else up to down
    }

    fun bounds(doc: GeoDoc): GeoBounds? {
        var w = Double.POSITIVE_INFINITY
        var s = Double.POSITIVE_INFINITY
        var e = Double.NEGATIVE_INFINITY
        var n = Double.NEGATIVE_INFINITY
        fun add(lon: Double, lat: Double) {
            if (lon < w) w = lon
            if (lon > e) e = lon
            if (lat < s) s = lat
            if (lat > n) n = lat
        }
        for (f in doc.features) for (g in f.geoms) when (g) {
            is GeoShape.Point -> add(g.lon, g.lat)
            is GeoShape.Line -> for (i in 0 until g.coords.size) add(g.coords.lon(i), g.coords.lat(i))
            is GeoShape.Polygon -> for (r in g.rings) for (i in 0 until r.size) add(r.lon(i), r.lat(i))
        }
        return if (w > e) null else GeoBounds(w, s, e, n)
    }

    fun formatDistance(m: Double): String = if (m < 1000) String.format(Locale.US, "%.0f m", m) else String.format(Locale.US, "%.2f km", m / 1000)
}

/** 1 本の線(軌跡・ルート)の数字のまとめ。 */
class GeoTrackStats(
    val name: String,
    val points: Int,
    val distance: Double,
    val up: Double?,
    val down: Double?,
    val minEle: Double?,
    val maxEle: Double?,
    val startTime: Long?,
    val endTime: Long?,
    /** 動いていた時間(ミリ秒)。止まっていた時間は含めない。時刻が無ければ null */
    val movingMs: Long?,
    /** 標高の変化(距離 m, 標高 m)。グラフ用に、多くても約 300 点に間引く */
    val profile: List<Pair<Double, Double>>,
) {
    val durationMs: Long? get() = if (startTime != null && endTime != null && endTime >= startTime) endTime - startTime else null
}

object GeoStats {
    /** 動いているとみなす速さの下限(m/秒)。これより遅い区間は「止まっている」。 */
    private const val MOVING_MPS = 0.3

    fun of(name: String, c: Coords): GeoTrackStats {
        var dist = 0.0
        var moving = 0L
        var start: Long? = null
        var end: Long? = null
        val t = c.time
        if (t != null) {
            for (v in t) if (v >= 0) { if (start == null) start = v; end = v }
        }
        var minE = Double.POSITIVE_INFINITY
        var maxE = Double.NEGATIVE_INFINITY
        val dists = DoubleArray(c.size)
        for (i in 0 until c.size) {
            if (i > 0) {
                val d = GeoMath.distance(c.lon(i - 1), c.lat(i - 1), c.lon(i), c.lat(i))
                dist += d
                if (t != null && t[i] >= 0 && t[i - 1] >= 0 && t[i] > t[i - 1]) {
                    val dt = t[i] - t[i - 1]
                    // 長い欠測(5 分以上)は、動いていた時間に入れない
                    if (dt < 300_000 && d / (dt / 1000.0) >= MOVING_MPS) moving += dt
                }
            }
            dists[i] = dist
            val e = c.ele?.get(i)
            if (e != null && !e.isNaN()) {
                if (e < minE) minE = e
                if (e > maxE) maxE = e
            }
        }
        // 標高がどの点も同じ(KML の「0」のような、入れただけの値)なら、標高の情報は無いものとする
        val flat = !minE.isInfinite() && maxE - minE < 0.01
        val climb = if (flat) null else GeoMath.climb(c)
        val prof = ArrayList<Pair<Double, Double>>()
        val ele = if (flat) null else c.ele
        if (ele != null) {
            val step = maxOf(1, c.size / 300)
            var i = 0
            while (i < c.size) {
                if (!ele[i].isNaN()) prof.add(dists[i] to ele[i])
                i += step
            }
            val last = c.size - 1
            if (last >= 0 && last % step != 0 && !ele[last].isNaN()) prof.add(dists[last] to ele[last])
        }
        return GeoTrackStats(
            name = name, points = c.size, distance = dist,
            up = climb?.first, down = climb?.second,
            minEle = if (minE.isInfinite() || flat) null else minE, maxEle = if (maxE.isInfinite() || flat) null else maxE,
            startTime = start, endTime = end,
            movingMs = if (t != null && start != null) moving else null,
            profile = prof,
        )
    }

    /** 文書の中の線(軌跡・ルート)ごとの数字。 */
    fun tracks(doc: GeoDoc): List<GeoTrackStats> {
        val out = ArrayList<GeoTrackStats>()
        for ((i, f) in doc.features.withIndex()) {
            if (f.kind != GeoKind.TRACK && f.kind != GeoKind.ROUTE) continue
            // 1 つの軌跡が複数の区間に分かれているときは、つなげて 1 本として数える
            val lines = f.geoms.filterIsInstance<GeoShape.Line>().map { it.coords }
            if (lines.isEmpty()) continue
            val joined = if (lines.size == 1) lines[0] else join(lines)
            out.add(of(f.name ?: "#${i + 1}", joined))
        }
        return out
    }

    private fun join(parts: List<Coords>): Coords {
        val b = Coords.Builder()
        for (p in parts) for (i in 0 until p.size) b.add(p.lon(i), p.lat(i), p.ele?.get(i) ?: Double.NaN, p.time?.get(i) ?: -1L)
        return b.build()
    }
}
