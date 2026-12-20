package local.filemanager

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private sealed interface PathLoad {
    data object Busy : PathLoad
    data class Ok(val path: Toolpath, val lines: FloatBuffer) : PathLoad
    data class Fail(override val message: String) : PathLoad, LoadFailure
}

private fun colorOf(t: GType): Color = when (t) {
    GType.OUTER -> Color(0xFFFF7D38)
    GType.INNER -> Color(0xFFE0B000)
    GType.INFILL -> Color(0xFFC0392B)
    GType.SOLID -> Color(0xFF9B6DD6)
    GType.SUPPORT -> Color(0xFF00B858)
    GType.OTHER -> Color(0xFF8AA0AA)
}

private fun nameOf(t: GType): String = Txt(
    when (t) {
        GType.OUTER -> R.string.gcode_type_outer
        GType.INNER -> R.string.gcode_type_inner
        GType.INFILL -> R.string.gcode_type_infill
        GType.SOLID -> R.string.gcode_type_solid
        GType.SUPPORT -> R.string.gcode_type_support
        GType.OTHER -> R.string.gcode_type_other
    },
)

/**
 * G-code を層ごとに立体で見る。下のつまみ・左右のボタン・再生で層を選ぶ。1 本指で回し、2 本指で拡大と移動、ダブルタップで元に戻る。
 * entries は 3MF の中の plate_N.gcode の名前(空なら、item そのものが G-code)。topExtra は、上に重ねるものの高さ。
 */
@Composable
internal fun GcodePane(fs: Fs, item: FileItem, entries: List<String>, bars: Boolean, onTap: () -> Unit, topExtra: Dp = 0.dp) {
    var plate by remember(item.path) { mutableIntStateOf(0) }
    val entry = entries.getOrNull(plate)
    val load = produceState<PathLoad>(PathLoad.Busy, item.path, entry) {
        value = PathLoad.Busy
        value = withContext(Dispatchers.IO) { DebugMode.stage("G-code の解析") {
            try {
                val path = fs.open(item.path).use { input ->
                    if (entry == null) Gcode.parse(input) { ensureActive() } else Gcode.parseEntry(input, entry) { ensureActive() }
                }
                ensureActive()
                // 表示用の領域に直接書く(同じ大きさの FloatArray を作らない)。書き終えたら、座標はもう要らないので手放す
                val lines = ByteBuffer.allocateDirect(path.layers.last().end * GcodeView.FLOATS_PER_LINE * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                GcodeView.fill(path, lines)
                lines.flip()
                PathLoad.Ok(path.withoutGeometry(), lines)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: OpException) {
                DebugMode.warn("読込", "#${DebugMode.cur} 例外を失敗として扱う", e)
                PathLoad.Fail(e.message ?: Txt(R.string.model_ui_001))
            } catch (e: Exception) {
                DebugMode.warn("読込", "#${DebugMode.cur} 例外を失敗として扱う", e)
                PathLoad.Fail(e.message ?: Txt(R.string.model_ui_002))
            } catch (e: OutOfMemoryError) {
                DebugMode.warn("読込", "#${DebugMode.cur} 例外を失敗として扱う", e)
                PathLoad.Fail(Txt(R.string.gcode_too_big))
            }
        } }
    }.value

    Column(
        Modifier.fillMaxSize().background(Pv.modelBg).statusBarsPadding()
            .padding(top = if (bars) 56.dp + topExtra else 0.dp).navigationBarsPadding(),
    ) {
        if (entries.size > 1) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                entries.indices.forEach { i ->
                    Text(
                        Txt(R.string.gcode_plate, i + 1), fontSize = 13.sp, color = if (i == plate) Color.White else Pv.text,
                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(if (i == plate) Color(0xFF3949AB) else Color.Transparent)
                            .clickable { plate = i }.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
        }
        when (load) {
            PathLoad.Busy -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Pv.text) }
            is PathLoad.Fail -> Box(
                Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }.padding(32.dp),
                contentAlignment = Alignment.Center,
            ) { Text(load.message, color = Pv.text) }
            is PathLoad.Ok -> LayerView(load.path, load.lines, bars, onTap, Modifier.weight(1f))
        }
    }
}

/** 見る向き。長い方が画面の横になるように yaw を決める。 */
private enum class Angle(val pitch: Float, val turn: Float, val label: Int) {
    TOP(90f, 0f, R.string.gcode_angle_top),
    DIAGONAL(35f, -30f, R.string.gcode_angle_diagonal),
    SIDE(0f, 0f, R.string.gcode_angle_side),
}

private val SPEEDS = listOf(0.5f, 1f, 2f, 4f)

/** 向き・大きさ。指で動かすたびに描き直す(画面の組み立て直しはしない)。 */
private class Camera {
    @Volatile var yaw = 0f
    @Volatile var pitch = 35f
    @Volatile var scale = 1f // 1mm が何ピクセルか
    @Volatile var zoom = 1f
    @Volatile var panX = 0f
    @Volatile var panY = 0f
    var width = 0f
    var height = 0f

    fun set(path: Toolpath, angle: Angle) {
        val long = if (path.maxY - path.minY > path.maxX - path.minX) 90f else 0f
        yaw = long + angle.turn
        pitch = angle.pitch
        zoom = 1f; panX = 0f; panY = 0f
        refit(path)
    }

    fun refit(path: Toolpath) {
        if (width > 0 && height > 0) scale = GcodeView.fit(path, yaw, pitch, width, height)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LayerView(path: Toolpath, lines: FloatBuffer, bars: Boolean, onTap: () -> Unit, modifier: Modifier) {
    val last = path.layers.lastIndex
    // 最初は、斜めから全体(最後の層まで積んだ形)
    var index by remember(path) { mutableIntStateOf(last) }
    var single by remember(path) { mutableStateOf(false) }
    var angle by remember(path) { mutableStateOf(Angle.DIAGONAL) }
    var playing by remember(path) { mutableStateOf(false) }
    var speed by remember { mutableIntStateOf(1) }
    var failed by remember(path) { mutableStateOf(false) }
    val camera = remember(path) { Camera() }
    val renderer = remember(path) { GcodeRenderer(path, lines, camera) { failed = true } }
    var glView by remember(path) { mutableStateOf<GLSurfaceView?>(null) }
    val back = Pv.modelBg
    val layer = path.layers[index.coerceIn(0, last)]

    renderer.back = floatArrayOf(back.red, back.green, back.blue)
    renderer.current = index
    renderer.single = single
    LaunchedEffect(index, single, back) { glView?.requestRender() }

    // 自動再生。全部を 1 倍で 12 秒くらい(層が少ないときは 1 秒に 3 層)
    LaunchedEffect(playing, speed, path) {
        if (!playing) return@LaunchedEffect
        val rate = maxOf(path.layers.size / 12f, 3f) * SPEEDS[speed]
        var position = index.toFloat()
        var before = withFrameNanos { it }
        while (position < last) {
            val now = withFrameNanos { it }
            position += (now - before) / 1e9f * rate
            before = now
            index = position.toInt().coerceIn(0, last)
        }
        playing = false
    }

    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds()
                .onSizeChanged {
                    val first = camera.width == 0f
                    camera.width = it.width.toFloat(); camera.height = it.height.toFloat()
                    if (first) camera.set(path, angle) else camera.refit(path)
                    glView?.requestRender()
                }
                .pointerInput(path) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var total = Offset.Zero
                        var moved = false // 指の遊びを超えて動いたら true(それまではタップとして扱えるように、何もしない)
                        var pinched = false // 2 本指の後に 1 本残っても、回さない
                        do {
                            val event = awaitPointerEvent()
                            val fingers = event.changes.count { it.pressed }
                            if (fingers >= 2) { pinched = true; moved = true }
                            if (fingers == 1 && !moved) {
                                total += event.changes.first { it.pressed }.positionChange()
                                moved = total.getDistance() > viewConfiguration.touchSlop
                            }
                            if (fingers == 1 && moved && !pinched) {
                                val d = event.changes.first { it.pressed }.positionChange()
                                camera.yaw += d.x * 0.4f
                                camera.pitch = (camera.pitch + d.y * 0.4f).coerceIn(0f, 90f)
                            } else if (fingers >= 2) {
                                val next = (camera.zoom * event.calculateZoom()).coerceIn(0.4f, 40f)
                                val k = next / camera.zoom
                                // 指の真ん中の位置がずれないように、拡大の分だけ移動する
                                val c = event.calculateCentroid(useCurrent = false) - Offset(size.width / 2f, size.height / 2f)
                                val move = event.calculatePan()
                                if (c.x.isFinite() && c.y.isFinite()) {
                                    camera.panX = c.x - (c.x - camera.panX) * k + move.x
                                    camera.panY = c.y - (c.y - camera.panY) * k + move.y
                                    camera.zoom = next
                                }
                            }
                            glView?.requestRender()
                            if (moved) event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(path) {
                    detectTapGestures(onTap = { onTap() }, onDoubleTap = { camera.set(path, angle); glView?.requestRender() })
                },
        ) {
            if (failed) Text(Txt(R.string.gcode_no_gl), color = Pv.text, modifier = Modifier.align(Alignment.Center).padding(32.dp))
            else key(path) { AndroidView(
                factory = { ctx ->
                    GLSurfaceView(ctx).apply {
                        setEGLContextClientVersion(3)
                        setEGLConfigChooser(SmoothConfig)
                        setRenderer(renderer)
                        renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                    }
                },
                update = { glView = it },
                modifier = Modifier.fillMaxSize(),
            ) }
        }

        if (bars) Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).background(Pv.panel).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 向き。押すと、その向きで全体が収まるように戻る
            Track {
                Angle.entries.forEach { a ->
                    Choice(Txt(a.label), a == angle, Modifier.weight(1f)) { angle = a; camera.set(path, a); glView?.requestRender() }
                }
            }
            Spacer(Modifier.height(6.dp))
            val height = String.format(Locale.US, "%.2f", layer.z)
            Text(Txt(R.string.gcode_layer_of, index + 1, path.layers.size) + Txt(R.string.sep_dot) + Txt(R.string.gcode_height, height), color = Pv.text, fontSize = 14.sp)
            if (path.layers.size > 1) {
                Slider(
                    value = index.toFloat(),
                    onValueChange = { playing = false; index = (it + 0.5f).toInt().coerceIn(0, last) },
                    valueRange = 0f..last.toFloat(),
                    colors = SliderDefaults.colors(thumbColor = Pv.accent, activeTrackColor = Pv.accent, inactiveTrackColor = Pv.line),
                    modifier = Modifier.fillMaxWidth().height(36.dp),
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        Track(Modifier.width(64.dp)) {
                            Choice("×" + SPEEDS[speed].let { if (it < 1f) "0.5" else it.toInt().toString() }, false, Modifier.weight(1f)) { speed = (speed + 1) % SPEEDS.size }
                        }
                    }
                    IconButton(onClick = { playing = false; if (index > 0) index-- }, enabled = index > 0) {
                        Icon(Icons.Default.ChevronLeft, Txt(R.string.gcode_prev), tint = if (index > 0) Pv.text else Pv.line)
                    }
                    Box(
                        Modifier.padding(horizontal = 8.dp).size(48.dp).clip(CircleShape).background(Pv.accent)
                            .clickable {
                                if (!playing && index >= last) index = 0
                                playing = !playing
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            Txt(if (playing) R.string.gcode_pause else R.string.gcode_play),
                            tint = if (Pv.dark) Color(0xFF141A52) else Color.White,
                        )
                    }
                    IconButton(onClick = { playing = false; if (index < last) index++ }, enabled = index < last) {
                        Icon(Icons.Default.ChevronRight, Txt(R.string.gcode_next), tint = if (index < last) Pv.text else Pv.line)
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        Track(Modifier.width(96.dp)) {
                            Choice(Txt(R.string.gcode_single), single, Modifier.weight(1f)) { single = !single }
                        }
                    }
                }
            }
            val used = remember(path) {
                val seen = BooleanArray(GType.entries.size)
                for (i in path.layers.first().start until path.layers.last().end) seen[path.types[i].toInt()] = true
                GType.entries.filter { seen[it.ordinal] }
            }
            FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
                for (t in used) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(colorOf(t)))
                        Spacer(Modifier.width(4.dp))
                        Text(nameOf(t), color = Pv.dim, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

/** 選ぶボタンを入れる、丸い土台(アプリの設定や︙メニューの切り替えと同じ見た目)。 */
@Composable
private fun Track(modifier: Modifier = Modifier.fillMaxWidth(), content: @Composable RowScope.() -> Unit) {
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(Color(if (Pv.dark) 0xFF37474F else 0xFFE9EFF1)).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), content = content)
}

@Composable
private fun Choice(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(34.dp).clip(RoundedCornerShape(6.dp)).background(if (on) Pv.accent else Color.Transparent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, fontSize = 13.sp, maxLines = 1, fontWeight = if (on) FontWeight.Bold else null,
            color = if (on) (if (Pv.dark) Color(0xFF141A52) else Color.White) else Pv.text,
        )
    }
}

/** 縁のギザギザとちらつきを抑える(1 点を 4 回調べる)。使えない端末では、抑えずに描く。 */
private object SmoothConfig : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        fun find(samples: Int): EGLConfig? {
            val es3 = 0x40 // EGL_OPENGL_ES3_BIT
            val want = intArrayOf(
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_DEPTH_SIZE, 24,
                EGL10.EGL_RENDERABLE_TYPE, es3, EGL10.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL10.EGL_SAMPLES, samples, EGL10.EGL_NONE,
            )
            val out = arrayOfNulls<EGLConfig>(64)
            val count = IntArray(1)
            if (!egl.eglChooseConfig(display, want, out, out.size, count)) return null
            // 色がもっと細かい形式が先に並ぶことがあるので、ちょうど 8 ビットのものを選ぶ
            val value = IntArray(1)
            return out.take(count[0]).filterNotNull().firstOrNull { c ->
                intArrayOf(EGL10.EGL_RED_SIZE, EGL10.EGL_GREEN_SIZE, EGL10.EGL_BLUE_SIZE).all { egl.eglGetConfigAttrib(display, c, it, value) && value[0] == 8 }
            }
        }
        return find(4) ?: find(0) ?: throw IllegalArgumentException("no EGL config")
    }
}

private class GcodeRenderer(private val path: Toolpath, private val lines: FloatBuffer, private val camera: Camera, private val onFail: () -> Unit) : GLSurfaceView.Renderer {
    @Volatile var current = 0
    @Volatile var single = false
    @Volatile var back = floatArrayOf(0f, 0f, 0f)

    private var program = 0
    private val buffers = IntArray(2)
    private val uniforms = HashMap<String, Int>()
    private var w = 1
    private var h = 1
    private val colors = FloatArray(GType.entries.size * 3).also { a ->
        GType.entries.forEachIndexed { i, t -> val c = colorOf(t); a[i * 3] = c.red; a[i * 3 + 1] = c.green; a[i * 3 + 2] = c.blue }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        program = link()
        if (program == 0) { Handler(Looper.getMainLooper()).post(onFail); return }
        for (n in listOf("uMvp", "uRot", "uColors", "uBack", "uCurrent", "uFade", "uPx")) uniforms[n] = GLES30.glGetUniformLocation(program, n)
        GLES30.glGenBuffers(2, buffers, 0)
        val box = ByteBuffer.allocateDirect(GcodeView.box.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        box.put(GcodeView.box).flip()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, GcodeView.box.size * 4, box, GLES30.GL_STATIC_DRAW)
        lines.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[1])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, lines.capacity() * 4, lines, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        w = width; h = height
    }

    override fun onDrawFrame(gl: GL10?) {
        val bg = back
        GLES30.glClearColor(bg[0], bg[1], bg[2], 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        if (program == 0) return
        val k = current.coerceIn(0, path.layers.lastIndex)
        // 「この層だけ」は、すぐ下の層を薄く重ねる。ふだんは最初の層から積み上げる
        val from = if (single) path.layers[(k - 1).coerceAtLeast(0)].start else 0
        val count = path.layers[k].end - from
        val yaw = camera.yaw
        val pitch = camera.pitch
        val r = GcodeView.rotation(yaw, pitch)

        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uniforms.getValue("uMvp"), 1, false, GcodeView.matrix(path, yaw, pitch, camera.scale * camera.zoom, camera.panX, camera.panY, w.toFloat(), h.toFloat()), 0)
        GLES30.glUniformMatrix3fv(uniforms.getValue("uRot"), 1, true, r, 0)
        GLES30.glUniform3fv(uniforms.getValue("uColors"), GType.entries.size, colors, 0)
        GLES30.glUniform3f(uniforms.getValue("uBack"), bg[0], bg[1], bg[2])
        GLES30.glUniform1f(uniforms.getValue("uCurrent"), k.toFloat())
        GLES30.glUniform1f(uniforms.getValue("uFade"), if (single) 0.78f else 0.22f)
        GLES30.glUniform1f(uniforms.getValue("uPx"), camera.scale * camera.zoom)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[0])
        for (i in 0..1) {
            GLES30.glEnableVertexAttribArray(i)
            GLES30.glVertexAttribPointer(i, 3, GLES30.GL_FLOAT, false, 24, i * 12)
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[1])
        val stride = GcodeView.FLOATS_PER_LINE * 4
        for (i in 2..3) {
            GLES30.glEnableVertexAttribArray(i)
            GLES30.glVertexAttribPointer(i, 4, GLES30.GL_FLOAT, false, stride, from * stride + (i - 2) * 16)
            GLES30.glVertexAttribDivisor(i, 1) // 線ごとに次の値へ
        }
        GLES30.glEnableVertexAttribArray(4)
        GLES30.glVertexAttribPointer(4, 1, GLES30.GL_FLOAT, false, stride, from * stride + 32)
        GLES30.glVertexAttribDivisor(4, 1)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLES, 0, GcodeView.box.size / 6, count)
        for (i in 0..4) { GLES30.glVertexAttribDivisor(i, 0); GLES30.glDisableVertexAttribArray(i) }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun link(): Int {
        fun compile(type: Int, src: String): Int {
            val sh = GLES30.glCreateShader(type)
            GLES30.glShaderSource(sh, src)
            GLES30.glCompileShader(sh)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(sh, GLES30.GL_COMPILE_STATUS, ok, 0)
            return if (ok[0] == 0) 0 else sh
        }
        val v = compile(GLES30.GL_VERTEX_SHADER, GcodeView.VERTEX_SHADER)
        val f = compile(GLES30.GL_FRAGMENT_SHADER, GcodeView.FRAGMENT_SHADER)
        if (v == 0 || f == 0) return 0
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, v)
        GLES30.glAttachShader(p, f)
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        return if (ok[0] == 0) 0 else p
    }
}

/** 3MF の「形」と「層」の切り替え。上のバーのすぐ下に、続きのように置く。 */
@Composable
internal fun ShapeLayerSwitch(layers: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    Box(modifier.fillMaxWidth().background(Pv.bar).padding(horizontal = 12.dp, vertical = 4.dp)) {
        Track {
            Choice(Txt(R.string.gcode_shape), !layers, Modifier.weight(1f)) { onChange(false) }
            Choice(Txt(R.string.gcode_layers), layers, Modifier.weight(1f)) { onChange(true) }
        }
    }
}
