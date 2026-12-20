package local.filemanager

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.PointF
import android.widget.Toast
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import java.util.Locale

/** 地図(PMTiles・MBTiles・GPX・KML・KMZ・GeoJSON・TCX)の画面。 */
@Composable
internal fun MapPane(vm: FmViewModel, fs: Fs, item: FileItem, bars: Boolean, onTap: () -> Unit) {
    val ctx = LocalContext.current
    val server = remember(item.path) { GeoServer() }
    DisposableEffect(server) { onDispose { server.stop() } }
    val load = produceState<MapLoad>(MapLoad.Busy, item.path) {
        value = withContext(Dispatchers.IO) { DebugMode.stage("地図データの解析") { loadMap(ctx, vm, fs, item, server) } }
    }.value
    when (load) {
        MapLoad.Busy -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Pv.text) }
        is MapLoad.Fail -> {
            val clip = LocalClipboardManager.current
            val copied = Txt(R.string.geo_copied)
            Column(
                Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }.padding(32.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SelectionContainer { Text(load.message, color = Pv.text) }
                TextButton(onClick = {
                    clip.setText(AnnotatedString(diagnosticHeader(ctx, item) + "\n" + load.message))
                    Toast.makeText(ctx, copied, Toast.LENGTH_SHORT).show()
                }) { Text(Txt(R.string.geo_copy)) }
            }
        }
        is MapLoad.Ok -> MapContent(load.model, fs, item)
    }
}

/** 地図の上でタップした点・線・面の情報。 */
private class Picked(val title: String, val lines: List<String>)

@Composable
private fun MapContent(model: MapModel, fs: Fs, item: FileItem) {
    val ctx = LocalContext.current
    val dark = Pv.dark
    var useSaved by remember { mutableStateOf(true) }
    var styleFailed by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var bgMenu by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Picked?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val base: BaseMap? = if (styleFailed) null else model.own ?: if (useSaved) model.saved else null
    val styleJson = remember(base, model.overlayUrl, dark) { MapStyle.build(base, model.overlayUrl, dark) }
    val density = ctx.resources.displayMetrics.density
    val mapView = remember {
        MapLibre.getInstance(ctx.applicationContext)
        GeoLog.install()
        // 出典の「i」ボタンは、画面の下の部品と重なるので出さない(出典は、下に小さく文字で出す)
        val opts = MapLibreMapOptions().localIdeographFontFamily("sans-serif").logoEnabled(false).attributionEnabled(false).compassEnabled(true)
        MapView(ctx, opts).also { it.onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleReady by remember { mutableStateOf(false) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var cameraSet by remember { mutableStateOf(false) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }

    DisposableEffect(mapView) {
        val failListener = MapView.OnDidFailLoadingMapListener { why ->
            GeoLog.add("E", "style", why ?: "")
            if (!styleFailed && (model.own != null || model.saved != null)) {
                styleFailed = true
                message = Txt(R.string.geo_style_failed)
            }
        }
        mapView.addOnDidFailLoadingMapListener(failListener)
        // デバッグモードの記録用(背景が出ない原因を、順を追って見られるようにする)
        mapView.addOnDidFinishLoadingStyleListener { DebugMode.d("地図") { "スタイルの読み込み完了" } }
        mapView.addOnSourceChangedListener { id -> DebugMode.d("地図") { "ソースが更新された: $id" } }
        mapView.addOnDidFinishLoadingMapListener { DebugMode.d("地図") { "地図の読み込み完了" } }
        mapView.addOnDidFinishRenderingMapListener { full -> DebugMode.d("地図") { "描画完了 fully=$full" } }
        mapView.addOnStyleImageMissingListener { id -> DebugMode.d("地図") { "画像が見つからない: $id" } }
        mapView.addOnRenderErrorListener { DebugMode.log("地図", "描画エラー") }
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.setTiltGesturesEnabled(true)
            m.uiSettings.setRotateGesturesEnabled(true)
            m.uiSettings.setAttributionEnabled(false)
            m.uiSettings.setLogoEnabled(false)
            m.addOnMapClickListener { ll -> pickAt(m, ll, model) { picked = it } }
        }
        onDispose { mapView.removeOnDidFailLoadingMapListener(failListener) }
    }

    val iconColors = remember(model) { model.doc?.let { GeoJsonOut.pointColors(it) } ?: emptySet() }
    LaunchedEffect(map, styleJson) {
        val m = map ?: return@LaunchedEffect
        styleReady = false
        DebugMode.d("地図") { "スタイルを設定 ${styleJson.length}文字 背景=${base?.url?.substringBefore("://")} 重ね=${model.overlayUrl != null}" }
        m.setStyle(Style.Builder().fromJson(styleJson)) { st ->
            DebugMode.d("地図") { "スタイル読み込み済み 層=${st.layers.size} ソース=${st.sources.map { it.id }}" }
            for (c in iconColors) runLogged("MapUi") { st.addImage(MapStyle.POINT_ICON_PREFIX + c, pointIcon(c, density)) }
            styleReady = true
        }
    }
    // 最初の見え方は、地図の部品の大きさが決まってから合わせる(先に合わせると、ずれる)
    LaunchedEffect(map, styleReady, viewSize) {
        val m = map ?: return@LaunchedEffect
        if (cameraSet || !styleReady || viewSize.width <= 0 || viewSize.height <= 0) return@LaunchedEffect
        cameraSet = true
        DebugMode.d("地図") { "最初の位置を合わせる 画面=${viewSize.width}x${viewSize.height}" }
        mapView.post { moveToData(m, model, (48 * density).toInt()) }
    }
    // お知らせは、しばらくしたら消す
    LaunchedEffect(message) {
        if (message != null) {
            delay(5000)
            message = null
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize().onSizeChanged { viewSize = it })

        // 出典(PMTiles・MBTiles に書いてあるもの)
        val attribution = (base ?: model.own ?: model.saved)?.info?.attribution
        if (attribution != null) {
            Text(
                attribution, color = Pv.dim, fontSize = 10.sp, maxLines = 1,
                modifier = Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 8.dp, bottom = 2.dp),
            )
        }

        // 下の部分: お知らせ・タップした物の情報・ボタン(上から順に並べて、重ならないようにする)
        Column(
            Modifier.align(Alignment.BottomEnd).fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            message?.let { m ->
                Text(
                    m, color = Color.White, fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xCC000000)).clickable { message = null }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            picked?.let { p ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Pv.panel).padding(start = 12.dp, top = 4.dp, end = 4.dp, bottom = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.title, color = Pv.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = { picked = null }) { Icon(Icons.Default.Close, Txt(R.string.geo_close), tint = Pv.dim) }
                    }
                    Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()).padding(end = 8.dp)) {
                        for (l in p.lines) Text(l, color = Pv.dim, fontSize = 13.sp)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RoundButton(Icons.Default.Info, Txt(R.string.geo_info)) { showInfo = true }
                if (model.isTiles || model.saved != null) {
                    Box {
                        RoundButton(Icons.Default.Layers, Txt(R.string.geo_background)) { bgMenu = true }
                        DropdownMenu(expanded = bgMenu, onDismissRequest = { bgMenu = false }) {
                            if (model.saved != null) {
                                DropdownMenuItem(
                                    text = { Text(Txt(R.string.geo_bg_none), fontWeight = if (!useSaved) androidx.compose.ui.text.font.FontWeight.Bold else null) },
                                    onClick = { bgMenu = false; useSaved = false },
                                )
                                DropdownMenuItem(
                                    text = { Text(Txt(R.string.geo_bg_default, model.savedName ?: ""), fontWeight = if (useSaved) androidx.compose.ui.text.font.FontWeight.Bold else null) },
                                    onClick = { bgMenu = false; useSaved = true },
                                )
                            }
                            if (model.isTiles) {
                                DropdownMenuItem(
                                    text = { Text(Txt(R.string.geo_bg_set_default)) },
                                    onClick = {
                                        bgMenu = false
                                        MapPrefs.set(ctx, fs.id, item)
                                        message = Txt(R.string.geo_bg_default_set)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showInfo) MapInfoDialog(model, base, item) { showInfo = false }
}

/** 点の印の絵: 色つきの丸に白い縁。dp の大きさで、画面の密度に合わせる。 */
private fun pointIcon(hex: String, density: Float): Bitmap {
    val px = (22 * density).toInt().coerceAtLeast(16)
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    bmp.density = (density * 160).toInt()
    val c = AndroidCanvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val mid = px / 2f
    paint.color = 0xFFFFFFFF.toInt()
    c.drawCircle(mid, mid, mid, paint)
    paint.color = runCatching { android.graphics.Color.parseColor(hex) }.getOrDefault(0xFFE53935.toInt())
    c.drawCircle(mid, mid, mid - 2f * density, paint)
    return bmp
}

@Composable
private fun RoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(24.dp)).background(Pv.panel).clickable(onClick = onClick).padding(12.dp),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = Pv.text) }
}

/** 最初の見え方: データ全体が入る位置。無ければ、背景の中心。 */
private fun moveToData(m: MapLibreMap, model: MapModel, pad: Int) {
    val b = model.bounds ?: model.own?.info?.bounds?.let { GeoBounds(it[0], it[1], it[2], it[3]) }
    val center = model.own?.info?.center
    runLogged("MapUi") {
        when {
            b != null && (b.east - b.west) > 1e-5 && (b.north - b.south) > 1e-5 && model.doc != null -> {
                val cam = m.getCameraForLatLngBounds(LatLngBounds.from(b.north, b.east, b.south, b.west), intArrayOf(pad, pad, pad, pad))
                if (cam != null) {
                    m.moveCamera(CameraUpdateFactory.newLatLngZoom(cam.target ?: LatLng(b.centerLat, b.centerLon), minOf(cam.zoom, 17.0)))
                } else {
                    m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(b.north, b.east, b.south, b.west), pad))
                }
            }
            b != null && model.doc != null -> m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(b.centerLat, b.centerLon), 15.0))
            center != null -> m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(center[1], center[0]), center[2].coerceIn(0.0, 22.0)))
            b != null -> m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(b.north, b.east, b.south, b.west), pad))
        }
    }
}

/** タップした近くの、重ねたもの(線・点・面)を調べて見せる。 */
private fun pickAt(m: MapLibreMap, ll: LatLng, model: MapModel, show: (Picked?) -> Unit): Boolean {
    if (model.overlayUrl == null) return false
    val pt: PointF = m.projection.toScreenLocation(ll)
    val r = 28f
    val found = m.queryRenderedFeatures(RectF(pt.x - r, pt.y - r, pt.x + r, pt.y + r), *MapStyle.OVERLAY_LAYERS.toTypedArray())
    DebugMode.d("地図") { "タップ ${"%.5f".format(ll.latitude)},${"%.5f".format(ll.longitude)} 見つかった=${found.size} ズーム=${"%.1f".format(m.cameraPosition.zoom)}" }
    if (found.isEmpty()) { show(null); return false }
    val props = (runLogged("MapUi") { Json.parse(found[0].toJson()) as? Map<*, *> }.getOrNull()?.get("properties") as? Map<*, *>) ?: emptyMap<String, Any?>()
    fun s(k: String) = (props[k] as? String)?.takeIf { it.isNotBlank() }
    val kind = when (s("_k")) {
        "track" -> Txt(R.string.geo_kind_track)
        "route" -> Txt(R.string.geo_kind_route)
        "waypoint" -> Txt(R.string.geo_kind_waypoint)
        else -> Txt(R.string.geo_kind_shape)
    }
    val lines = ArrayList<String>()
    lines.add(kind)
    s("folder")?.let { lines.add(it) }
    s("desc")?.let { lines.add(stripTags(it)) }
    for ((k, v) in props) {
        val key = k as? String ?: continue
        if (key.startsWith("p_") && v is String) lines.add("${key.removePrefix("p_")}: $v")
    }
    lines.add(String.format(Locale.US, "%.6f, %.6f", ll.latitude, ll.longitude))
    show(Picked(s("name") ?: kind, lines))
    return true
}

/** KML の説明は HTML のことが多いので、タグを除いて文字だけにする。 */
internal fun stripTags(html: String): String {
    val sb = StringBuilder()
    var inTag = false
    for (c in html) {
        when {
            c == '<' -> inTag = true
            c == '>' && inTag -> { inTag = false; sb.append(' ') }
            !inTag -> sb.append(c)
        }
    }
    return sb.toString().replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace(Regex("[ \\t]+"), " ").replace(Regex("\\s*\\n\\s*"), "\n").trim().take(1500)
}

// ---------------------------------------------------------------- 情報の窓

@Composable
private fun MapInfoDialog(model: MapModel, base: BaseMap?, item: FileItem, onClose: () -> Unit) {
    val doc = model.doc
    val tile = (model.own ?: base)?.info
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val log = remember { GeoLog.recent() }
    val copied = Txt(R.string.geo_copied)
    val text = infoText(ctx, model, base, item, log)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(model.title, maxLines = 2) },
        text = {
            SelectionContainer {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (doc != null) {
                    val tracks = doc.features.count { it.kind == GeoKind.TRACK || it.kind == GeoKind.ROUTE }
                    val points = doc.features.count { it.kind == GeoKind.WAYPOINT }
                    val shapes = doc.features.count { it.kind == GeoKind.SHAPE }
                    Text(Txt(R.string.geo_counts, tracks, points, shapes), fontSize = 13.sp)
                    Text(Txt(R.string.geo_stat_points, doc.pointCount), fontSize = 13.sp)
                    for (t in model.stats) {
                        Text(t.name, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp))
                        Text(Txt(R.string.geo_stat_distance, GeoMath.formatDistance(t.distance)), fontSize = 13.sp)
                        if (t.up != null && t.down != null) Text(Txt(R.string.geo_stat_climb, "%.0f".format(t.up), "%.0f".format(t.down)), fontSize = 13.sp)
                        if (t.minEle != null && t.maxEle != null) Text(Txt(R.string.geo_stat_ele, "%.0f".format(t.minEle), "%.0f".format(t.maxEle)), fontSize = 13.sp)
                        t.startTime?.let { Text(Txt(R.string.geo_stat_start, FileOps.formatDate(it)), fontSize = 13.sp) }
                        t.durationMs?.let { Text(Txt(R.string.geo_stat_duration, formatDuration(it)), fontSize = 13.sp) }
                        t.movingMs?.let { if (it > 0) Text(Txt(R.string.geo_stat_moving, formatDuration(it)), fontSize = 13.sp) }
                        if (t.profile.size >= 2) ElevationChart(t.profile)
                    }
                    for (n in model.notes) Text(n, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
                }
                if (tile != null) {
                    val top = if (doc != null) 14.dp else 0.dp
                    Text(Txt(R.string.geo_tile_format, tile.format.name, tile.schema.name), fontSize = 13.sp, modifier = Modifier.padding(top = top))
                    Text(Txt(R.string.geo_tile_zoom, tile.minZoom, tile.maxZoom), fontSize = 13.sp)
                    if (tile.layers.isNotEmpty()) Text(Txt(R.string.geo_tile_layers, tile.layers.joinToString(", ")), fontSize = 13.sp)
                    tile.attribution?.let { Text(Txt(R.string.geo_tile_attr, it), fontSize = 13.sp) }
                }
                // 描画で出た警告・エラー(背景が出ないときの原因を調べるため)
                if (log.isNotEmpty()) {
                    Text(Txt(R.string.geo_log_title), fontSize = 12.sp, modifier = Modifier.padding(top = 14.dp))
                    for (l in log) Text(l, fontSize = 10.sp, lineHeight = 13.sp)
                }
            }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                clip.setText(AnnotatedString(text))
                Toast.makeText(ctx, copied, Toast.LENGTH_SHORT).show()
            }) { Text(Txt(R.string.geo_copy)) }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(Txt(R.string.geo_close)) } },
    )
}

/** 不具合を知らせるときに添える、端末とファイルの情報(URL や合言葉は入れない)。 */
private fun diagnosticHeader(ctx: android.content.Context, item: FileItem): String =
    "ファイラー ${runLogged("MapUi") { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()} / Android ${android.os.Build.VERSION.RELEASE}(API ${android.os.Build.VERSION.SDK_INT}) / ${android.os.Build.MODEL}\n" +
        "ファイル: ${item.name}(${item.size} バイト)"

/** 「情報」の窓の中身を、そのままコピーして送れる文字にする。 */
private fun infoText(ctx: android.content.Context, model: MapModel, base: BaseMap?, item: FileItem, log: List<String>): String {
    val sb = StringBuilder(diagnosticHeader(ctx, item)).append('\n')
    val doc = model.doc
    if (doc != null) {
        val tracks = doc.features.count { it.kind == GeoKind.TRACK || it.kind == GeoKind.ROUTE }
        val points = doc.features.count { it.kind == GeoKind.WAYPOINT }
        val shapes = doc.features.count { it.kind == GeoKind.SHAPE }
        sb.append(Txt(R.string.geo_counts, tracks, points, shapes)).append('\n')
        sb.append(Txt(R.string.geo_stat_points, doc.pointCount)).append('\n')
        for (t in model.stats) {
            sb.append('\n').append(t.name).append('\n')
            sb.append(Txt(R.string.geo_stat_distance, GeoMath.formatDistance(t.distance))).append('\n')
            if (t.up != null && t.down != null) sb.append(Txt(R.string.geo_stat_climb, "%.0f".format(t.up), "%.0f".format(t.down))).append('\n')
            if (t.minEle != null && t.maxEle != null) sb.append(Txt(R.string.geo_stat_ele, "%.0f".format(t.minEle), "%.0f".format(t.maxEle))).append('\n')
            t.startTime?.let { sb.append(Txt(R.string.geo_stat_start, FileOps.formatDate(it))).append('\n') }
            t.durationMs?.let { sb.append(Txt(R.string.geo_stat_duration, formatDuration(it))).append('\n') }
        }
        for (n in model.notes) sb.append(n).append('\n')
    }
    val tile = (model.own ?: base)?.info
    if (tile != null) {
        sb.append('\n').append(Txt(R.string.geo_tile_format, tile.format.name, tile.schema.name)).append('\n')
        sb.append(Txt(R.string.geo_tile_zoom, tile.minZoom, tile.maxZoom)).append('\n')
        if (tile.layers.isNotEmpty()) sb.append(Txt(R.string.geo_tile_layers, tile.layers.joinToString(", "))).append('\n')
        tile.attribution?.let { sb.append(Txt(R.string.geo_tile_attr, it)).append('\n') }
    }
    sb.append("背景のURLの種類: ").append((model.own ?: base)?.url?.substringBefore("://", "なし") ?: "なし").append('\n')
    if (log.isNotEmpty()) {
        sb.append('\n').append(Txt(R.string.geo_log_title)).append('\n')
        for (l in log) sb.append(l).append('\n')
    } else {
        sb.append("\n(描画の記録: なし)\n")
    }
    return sb.toString()
}

internal fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
}

/** 距離に対する標高の変化(小さな折れ線グラフ)。 */
@Composable
private fun ElevationChart(profile: List<Pair<Double, Double>>) {
    val lineColor = Pv.accent
    val grid = Pv.line
    Canvas(Modifier.fillMaxWidth().height(72.dp).padding(top = 6.dp)) {
        val maxD = profile.last().first.coerceAtLeast(1.0)
        val minE = profile.minOf { it.second }
        val maxE = profile.maxOf { it.second }
        val span = (maxE - minE).coerceAtLeast(10.0)
        val w = size.width
        val h = size.height
        drawLine(grid, Offset(0f, h), Offset(w, h), 1f)
        val path = Path()
        profile.forEachIndexed { i, (d, e) ->
            val x = (d / maxD * w).toFloat()
            val y = (h - ((e - minE) / span * h)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, lineColor, style = Stroke(width = 2.5f))
    }
}
