package local.filemanager

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sqrt

/** モデルと、貼る画像。images は、モデルの画像(textures と同じ番号)のあとに、影の画像が続く。 */
private class PmxScene(
    val model: PmxModel,
    val images: List<Bitmap?>,
    /** 材質ごとの、影の画像の images の中の番号。無ければ -1 */
    val shadowOf: IntArray,
    /** 貼る予定の画像の数と、読めた数(表示用) */
    val wanted: Int,
    val got: Int,
    /** MikuMikuDance の設定(.emd)があり、影の画像で陰影をつけるか */
    val cel: Boolean,
)

private sealed interface PmxLoad {
    data object Busy : PmxLoad
    class Ok(val scene: PmxScene) : PmxLoad
    data class Fail(override val message: String) : PmxLoad, LoadFailure
}

/** モデルの画像を読むときの、長い辺の上限(ピクセル)。枚数が多いほど小さくする(4096 四方を何枚も読むと、メモリが足りなくなるため)。 */
private fun textureSide(count: Int): Int {
    val budget = 128L * 1024 * 1024
    for (side in intArrayOf(2048, 1024, 512)) if (count.toLong() * side * side * 4 <= budget) return side
    return 256
}

/** 影の画像は、なだらかな色なので、小さめで足りる。 */
private const val SHADOW_SIDE = 1024

/** モデルの画像の名前(「textures\a.png」など)から、同じフォルダの下にあるファイルを探す。大文字小文字は区別しない。 */
internal fun findPmxTexture(fs: Fs, dir: String, rel: String): FileItem? {
    val parts = rel.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
    if (parts.isEmpty() || parts.any { it == ".." }) return null
    var cur = dir
    for ((i, seg) in parts.withIndex()) {
        val list = fs.list(cur) ?: return null
        val hit = list.firstOrNull { it.name == seg } ?: list.firstOrNull { it.name.equals(seg, ignoreCase = true) } ?: return null
        if (i == parts.lastIndex) return if (hit.isDir) null else hit
        if (!hit.isDir) return null
        cur = hit.path
    }
    return null
}

private fun decodeTexture(fs: Fs, dir: String, rel: String, maxSide: Int): Bitmap? = try {
    val f = findPmxTexture(fs, dir, rel)
    if (f == null) null else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        fs.open(f.path).use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        val side = maxOf(bounds.outWidth, bounds.outHeight)
        while (side / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        fs.open(f.path).use { BitmapFactory.decodeStream(it, null, opts) }
    }
} catch (e: Exception) {
    null
} catch (e: OutOfMemoryError) {
    null
}

/** 文字のファイル(.emd・.fx)を読む。大きすぎるものや、読めないものは null。 */
private fun readSmallText(fs: Fs, dir: String, rel: String): String? = try {
    val f = findPmxTexture(fs, dir, rel)
    if (f == null || f.size > 1024 * 1024) null else fs.open(f.path).use { String(it.readBytes(), Charsets.UTF_8) }
} catch (e: Exception) {
    null
}

private fun loadPmx(fs: Fs, item: FileItem): PmxLoad = try {
    val model = fs.open(item.path).use { Pmx.parse(it, item.size) }
    val dir = fs.parent(item.path) ?: "/"
    val used = HashSet<Int>()
    for (m in model.materials) {
        if (m.diffuse[3] <= 0.001f) continue // 透明で描かない材質(表情の色変えなど)の画像は、読まない
        if (m.texture >= 0) used.add(m.texture)
        if (m.sphere >= 0 && m.sphereMode > 0) used.add(m.sphere)
    }
    val side = textureSide(used.size)
    val images = ArrayList<Bitmap?>()
    for ((i, rel) in model.textures.withIndex()) images.add(if (i in used) decodeTexture(fs, dir, rel, side) else null)
    var wanted = used.size
    var got = used.count { images[it] != null }

    // 同じ名前の .emd があれば、材質ごとの影の画像をたどる(AlternativeFull)
    val base = item.name.substringBeforeLast('.')
    val emd = readSmallText(fs, dir, "$base.emd")
    val shadowOf = IntArray(model.materials.size) { -1 }
    var cel = false
    if (emd != null) {
        val map = MmdFx.shadowTextures(emd) { readSmallText(fs, dir, it) }
        val index = HashMap<String, Int>()
        for ((m, path) in map) {
            if (m !in shadowOf.indices) continue
            val k = index.getOrPut(path) {
                wanted++
                val b = decodeTexture(fs, dir, path, SHADOW_SIDE)
                if (b != null) got++
                images.add(b)
                images.size - 1
            }
            if (images[k] != null) { shadowOf[m] = k; cel = true }
        }
    }
    PmxLoad.Ok(PmxScene(model, images, shadowOf, wanted, got, cel))
} catch (e: OpException) {
    DebugMode.warn("読込", "#${DebugMode.cur} 例外を失敗として扱う", e)
    PmxLoad.Fail(e.message ?: Txt(R.string.model_ui_001))
} catch (e: Exception) {
    DebugMode.warn("読込", "#${DebugMode.cur} 例外を失敗として扱う", e)
    PmxLoad.Fail(e.message ?: Txt(R.string.model_ui_002))
} catch (e: OutOfMemoryError) {
    DebugMode.warn("読込", "#${DebugMode.cur} 例外を失敗として扱う", e)
    PmxLoad.Fail(Txt(R.string.model_ui_003))
}

/**
 * PMX(MikuMikuDance のモデル)の表示。画像(テクスチャ)を貼って、初期の姿勢のまま見せる。
 * 同じ名前の .emd があるモデルは、影の画像によるアニメ調の陰影をつける。光沢の画像(スフィア)と輪郭線も描く。
 * 1 本指のドラッグで回す、ピンチで拡大・縮小、2 本指で移動、ダブルタップで元の向きに戻す。
 */
@Composable
internal fun PmxPane(fs: Fs, item: FileItem, bars: Boolean, onTap: () -> Unit) {
    val load = produceState<PmxLoad>(PmxLoad.Busy, item.path) {
        value = withContext(Dispatchers.IO) { DebugMode.stage("PMX の解析") { loadPmx(fs, item) } }
    }.value
    when (load) {
        PmxLoad.Busy -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Pv.text) }
        is PmxLoad.Fail -> Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }) {
            Text(load.message, color = Pv.text, modifier = Modifier.align(Alignment.Center).padding(32.dp))
        }
        is PmxLoad.Ok -> PmxView(load.scene, bars, onTap)
    }
}

@Composable
private fun PmxView(scene: PmxScene, bars: Boolean, onTap: () -> Unit) {
    val renderer = remember(scene) { PmxRenderer(scene) }
    val darkBg = Pv.dark
    renderer.dark = darkBg
    var glView by remember(scene) { mutableStateOf<GLSurfaceView?>(null) }
    LaunchedEffect(darkBg) { glView?.requestRender() }
    Box(
        Modifier.fillMaxSize().background(Pv.modelBg)
            .pointerInput(renderer) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val fingers = event.changes.count { it.pressed }
                        if (fingers == 1) {
                            val d = event.changes.first { it.pressed }.positionChange()
                            renderer.rotate(d.x, d.y)
                        } else if (fingers >= 2) {
                            renderer.zoomBy(event.calculateZoom())
                            val p = event.calculatePan()
                            renderer.pan(p.x, p.y, size.height.toFloat())
                        }
                        glView?.requestRender()
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(renderer) {
                detectTapGestures(onTap = { onTap() }, onDoubleTap = { renderer.reset(); glView?.requestRender() })
            },
    ) {
        AndroidView(
            factory = { ctx ->
                GLSurfaceView(ctx).apply {
                    setEGLContextClientVersion(3)
                    setEGLConfigChooser(PmxConfigChooser())
                    setRenderer(renderer)
                    renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                }
            },
            update = { glView = it },
            modifier = Modifier.fillMaxSize(),
        )
        ResetViewButton { renderer.reset(); glView?.requestRender() }
        if (bars) {
            val m = scene.model
            Text(
                Txt(R.string.pmx_info, m.triangles, m.materials.size, scene.wanted, scene.got) + if (scene.cel) Txt(R.string.pmx_info_cel) else "",
                color = Color(0xFFCCCCCC), fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().background(Color(0x99000000)).padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

/** 奥行き(深度)は 24 ビット、できれば 4 倍のなめらか処理(MSAA)つき。使えなければ、順に落とす。 */
private class PmxConfigChooser : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: javax.microedition.khronos.egl.EGL10, display: javax.microedition.khronos.egl.EGLDisplay): EGLConfig {
        val es3 = 0x40 // EGL_OPENGL_ES3_BIT
        for ((depth, samples) in listOf(24 to 4, 24 to 0, 16 to 0)) {
            val spec = ArrayList<Int>()
            spec += listOf(0x3024, 8, 0x3023, 8, 0x3022, 8, 0x3021, 8, 0x3025, depth, 0x3040, es3)
            if (samples > 0) spec += listOf(0x3032, 1, 0x3031, samples)
            spec += 0x3038
            val configs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            if (egl.eglChooseConfig(display, spec.toIntArray(), configs, 1, num) && num[0] > 0 && configs[0] != null) return configs[0]!!
        }
        throw IllegalStateException("no EGL config")
    }
}

private const val PMX_VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
uniform mat4 uMvp;
uniform mat4 uMv;
out vec3 vNormal;
out vec3 vPos;
out vec2 vUv;
void main() {
    vNormal = mat3(uMv) * aNormal;
    vPos = (uMv * vec4(aPos, 1.0)).xyz;
    vUv = aUv;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

// MMD のシェーダー AlternativeFull と同じ考え方: 明るい側は「元の画像」、影の側は「影の画像」を、
// 明るさ d(法線と光の向きの内積)が 0.1 のところで、くっきり切り替える。光沢の画像(スフィア)は、足す・掛ける。
// 向きは、面の表裏に頼らず、「見ている人の側」に法線を向けて決める。
private const val PMX_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec3 vNormal;
in vec3 vPos;
in vec2 vUv;
uniform sampler2D uTex;
uniform sampler2D uSdw;
uniform sampler2D uSph;
uniform float uHasTex;
uniform float uHasSdw;
uniform float uSphMode;
uniform float uCel;
uniform vec4 uDiffuse;
out vec4 outColor;
void main() {
    vec4 t = uHasTex > 0.5 ? texture(uTex, vUv) : vec4(1.0);
    float a = uDiffuse.a * t.a;
    if (a < 0.02) discard;
    vec3 n = normalize(vNormal);
    if (dot(n, -vPos) < 0.0) n = -n;
    vec3 lightDir = normalize(vec3(0.5, 1.0, 0.5));
    float d = clamp(dot(n, lightDir), 0.0, 1.0);
    vec3 lit = (uHasTex > 0.5 ? t.rgb : vec3(1.0)) * uDiffuse.rgb;
    vec3 shade = uHasSdw > 0.5 ? texture(uSdw, vUv).rgb : lit;
    if (uSphMode > 0.5) {
        vec3 s = texture(uSph, vec2(n.x * 0.5 + 0.5, -n.y * 0.5 + 0.5)).rgb;
        float m = max(s.r, max(s.g, s.b));
        if (uSphMode > 1.5) { lit += s; shade += s; d += m; } else { lit *= s; shade *= s; d *= m; }
    }
    vec3 c;
    if (uCel > 0.5) {
        c = mix(shade, lit, smoothstep(0.09, 0.106, min(d, 1.0)));
    } else {
        c = lit * (0.8 + 0.3 * d);
    }
    outColor = vec4(c, a);
}
"""

// 輪郭線: 面を法線の向きにふくらませて、裏側の面だけを、材質ごとの色で塗る
private const val EDGE_VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 3) in float aEdge;
uniform mat4 uMvp;
uniform float uEdgeSize;
void main() {
    vec3 p = aPos + aNormal * (uEdgeSize * aEdge * 0.04);
    gl_Position = uMvp * vec4(p, 1.0);
}
"""

private const val EDGE_FRAGMENT_SHADER = """#version 300 es
precision mediump float;
uniform vec4 uEdgeColor;
out vec4 outColor;
void main() {
    outColor = vec4(uEdgeColor.rgb, 1.0);
}
"""

private class PmxRenderer(private val scene: PmxScene) : GLSurfaceView.Renderer {
    private val model = scene.model

    @Volatile private var yaw = 0f
    @Volatile var dark = true
    @Volatile private var pitch = 0f
    @Volatile private var zoom = 1f
    @Volatile private var panX = 0f
    @Volatile private var panY = 0f

    private var program = 0
    private var edgeProgram = 0
    private var vbo = 0
    private var ebo = 0
    private var uMvp = 0
    private var uMv = 0
    private var uTex = 0
    private var uSdw = 0
    private var uSph = 0
    private var uHasTex = 0
    private var uHasSdw = 0
    private var uSphMode = 0
    private var uCel = 0
    private var uDiffuse = 0
    private var eMvp = 0
    private var eSize = 0
    private var eColor = 0
    private var texIds = IntArray(0)
    private var aspect = 1f

    // 左手系(PMX)を右手系にするため、Z の向きを反転して描く
    private val cx = (model.min[0] + model.max[0]) / 2
    private val cy = (model.min[1] + model.max[1]) / 2
    private val cz = -(model.min[2] + model.max[2]) / 2
    private val radius = (sqrt(sq(model.max[0] - model.min[0]) + sq(model.max[1] - model.min[1]) + sq(model.max[2] - model.min[2])) / 2f).coerceAtLeast(1e-6f)

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val mdl = FloatArray(16)
    private val mv = FloatArray(16)
    private val mvp = FloatArray(16)

    private fun sq(v: Float) = v * v

    fun rotate(dx: Float, dy: Float) {
        yaw += dx * 0.45f
        pitch = (pitch + dy * 0.45f).coerceIn(-89f, 89f)
    }

    fun zoomBy(z: Float) {
        zoom = (zoom * z).coerceIn(0.2f, 12f)
    }

    fun pan(dx: Float, dy: Float, viewHeightPx: Float) {
        val k = 2.2f / viewHeightPx.coerceAtLeast(1f)
        panX += dx * k
        panY -= dy * k
    }

    fun reset() {
        yaw = 0f
        pitch = 0f
        zoom = 1f
        panX = 0f
        panY = 0f
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        // Z を反転して描くので、PMX の表(画面で時計回り)が、そのまま時計回りになる
        GLES30.glFrontFace(GLES30.GL_CW)
        program = link(PMX_VERTEX_SHADER, PMX_FRAGMENT_SHADER)
        edgeProgram = link(EDGE_VERTEX_SHADER, EDGE_FRAGMENT_SHADER)
        uMvp = GLES30.glGetUniformLocation(program, "uMvp")
        uMv = GLES30.glGetUniformLocation(program, "uMv")
        uTex = GLES30.glGetUniformLocation(program, "uTex")
        uSdw = GLES30.glGetUniformLocation(program, "uSdw")
        uSph = GLES30.glGetUniformLocation(program, "uSph")
        uHasTex = GLES30.glGetUniformLocation(program, "uHasTex")
        uHasSdw = GLES30.glGetUniformLocation(program, "uHasSdw")
        uSphMode = GLES30.glGetUniformLocation(program, "uSphMode")
        uCel = GLES30.glGetUniformLocation(program, "uCel")
        uDiffuse = GLES30.glGetUniformLocation(program, "uDiffuse")
        eMvp = GLES30.glGetUniformLocation(edgeProgram, "uMvp")
        eSize = GLES30.glGetUniformLocation(edgeProgram, "uEdgeSize")
        eColor = GLES30.glGetUniformLocation(edgeProgram, "uEdgeColor")

        // 頂点: 位置 3・法線 3・UV 2・輪郭の太さ 1(Z は反転)
        val n = model.vertexCount
        val vb = ByteBuffer.allocateDirect(n * STRIDE_FLOATS * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (i in 0 until n) {
            vb.put(model.positions[i * 3]); vb.put(model.positions[i * 3 + 1]); vb.put(-model.positions[i * 3 + 2])
            vb.put(model.normals[i * 3]); vb.put(model.normals[i * 3 + 1]); vb.put(-model.normals[i * 3 + 2])
            vb.put(model.uvs[i * 2]); vb.put(model.uvs[i * 2 + 1])
            vb.put(model.edgeScales[i])
        }
        vb.flip()
        val ib = ByteBuffer.allocateDirect(model.indices.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
        ib.put(model.indices)
        ib.flip()
        val ids = IntArray(2)
        GLES30.glGenBuffers(2, ids, 0)
        vbo = ids[0]
        ebo = ids[1]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, n * STRIDE_FLOATS * 4, vb, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ebo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, model.indices.size * 4, ib, GLES30.GL_STATIC_DRAW)

        // 画像
        texIds = IntArray(scene.images.size)
        for ((i, bmp) in scene.images.withIndex()) {
            if (bmp == null || bmp.isRecycled) continue
            val t = IntArray(1)
            GLES30.glGenTextures(1, t, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t[0])
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
            texIds[i] = t[0]
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        aspect = width.toFloat() / height.coerceAtLeast(1)
    }

    private fun bindAttribs(withUv: Boolean) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ebo)
        val stride = STRIDE_FLOATS * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12)
        if (withUv) {
            GLES30.glEnableVertexAttribArray(2)
            GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, 24)
        } else {
            GLES30.glEnableVertexAttribArray(3)
            GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, stride, 32)
        }
    }

    private fun bindTexture(unit: Int, id: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (dark) GLES30.glClearColor(0.13f, 0.15f, 0.17f, 1f) else GLES30.glClearColor(0.925f, 0.937f, 0.945f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        if (program == 0) return
        val s = zoom / radius
        Matrix.setIdentityM(mdl, 0)
        Matrix.rotateM(mdl, 0, pitch, 1f, 0f, 0f)
        Matrix.rotateM(mdl, 0, yaw, 0f, 1f, 0f)
        Matrix.scaleM(mdl, 0, s, s, s)
        Matrix.translateM(mdl, 0, -cx, -cy, -cz)
        Matrix.setIdentityM(view, 0)
        Matrix.translateM(view, 0, panX, panY, -3.4f)
        // モデル(半径 zoom の球)がちょうど入る範囲にして、奥行きの精度を上げる(重なった服が、ちらつかないように)
        val near = (3.4f - zoom * 1.05f).coerceAtLeast(0.1f)
        val far = 3.4f + zoom * 1.05f
        Matrix.perspectiveM(proj, 0, 40f, aspect, near, far)
        Matrix.multiplyMM(mv, 0, view, 0, mdl, 0)
        Matrix.multiplyMM(mvp, 0, proj, 0, mv, 0)

        // 1. 輪郭線(裏側の面を、ふくらませて塗る)
        if (edgeProgram != 0) {
            GLES30.glUseProgram(edgeProgram)
            GLES30.glUniformMatrix4fv(eMvp, 1, false, mvp, 0)
            bindAttribs(withUv = false)
            GLES30.glEnable(GLES30.GL_CULL_FACE)
            GLES30.glCullFace(GLES30.GL_FRONT)
            var offset = 0
            for (m in model.materials) {
                if (m.edge && m.indexCount > 0 && m.diffuse[3] > 0.001f && m.edgeColor[3] > 0.001f) {
                    GLES30.glUniform1f(eSize, m.edgeSize)
                    GLES30.glUniform4f(eColor, m.edgeColor[0], m.edgeColor[1], m.edgeColor[2], m.edgeColor[3])
                    GLES30.glDrawElements(GLES30.GL_TRIANGLES, m.indexCount, GLES30.GL_UNSIGNED_INT, offset * 4)
                }
                offset += m.indexCount
            }
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            GLES30.glDisableVertexAttribArray(3)
        }

        // 2. 本体(材質は、ファイルの順に重ねる。半透明のまつ毛などが、後ろのものを隠さないように)
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(uMv, 1, false, mv, 0)
        GLES30.glUniform1i(uTex, 0)
        GLES30.glUniform1i(uSdw, 1)
        GLES30.glUniform1i(uSph, 2)
        GLES30.glUniform1f(uCel, if (scene.cel) 1f else 0f)
        bindAttribs(withUv = true)
        var offset = 0
        for ((mi, m) in model.materials.withIndex()) {
            if (m.indexCount > 0 && m.diffuse[3] > 0.001f) {
                val tid = if (m.texture in texIds.indices) texIds[m.texture] else 0
                val sdwImg = scene.shadowOf.getOrElse(mi) { -1 }
                val sid = if (sdwImg in texIds.indices) texIds[sdwImg] else 0
                val sphId = if (m.sphere in texIds.indices && m.sphereMode > 0) texIds[m.sphere] else 0
                GLES30.glUniform4f(uDiffuse, m.diffuse[0], m.diffuse[1], m.diffuse[2], m.diffuse[3])
                GLES30.glUniform1f(uHasTex, if (tid != 0) 1f else 0f)
                GLES30.glUniform1f(uHasSdw, if (sid != 0) 1f else 0f)
                GLES30.glUniform1f(uSphMode, if (sphId != 0) m.sphereMode.coerceAtMost(2).toFloat() else 0f)
                if (tid != 0) bindTexture(0, tid)
                if (sid != 0) bindTexture(1, sid)
                if (sphId != 0) bindTexture(2, sphId)
                GLES30.glDrawElements(GLES30.GL_TRIANGLES, m.indexCount, GLES30.GL_UNSIGNED_INT, offset * 4)
            }
            offset += m.indexCount
        }
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glDisableVertexAttribArray(2)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun link(vs: String, fs: String): Int {
        fun compile(type: Int, src: String): Int {
            val sh = GLES30.glCreateShader(type)
            GLES30.glShaderSource(sh, src)
            GLES30.glCompileShader(sh)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(sh, GLES30.GL_COMPILE_STATUS, ok, 0)
            return if (ok[0] == 0) 0 else sh
        }
        val v = compile(GLES30.GL_VERTEX_SHADER, vs)
        val f = compile(GLES30.GL_FRAGMENT_SHADER, fs)
        if (v == 0 || f == 0) return 0
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, v)
        GLES30.glAttachShader(p, f)
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        return if (ok[0] == 0) 0 else p
    }

    private companion object {
        /** 位置 3・法線 3・UV 2・輪郭の太さ 1 */
        const val STRIDE_FLOATS = 9
    }
}
