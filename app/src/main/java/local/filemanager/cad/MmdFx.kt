package local.filemanager

/**
 * MikuMikuDance の、モデルと同じ名前の設定ファイル(.emd)と、材質ごとのシェーダー(.fx)から、
 * 「材質の番号 → 影の画像」を引く。AlternativeFull というシェーダーが使う、影の色の画像(TEXTURE_SHADOW)。
 * 返す名前は、PMX のあるフォルダからの相対パス(区切りは /)。書庫やフォルダの外に出る名前は捨てる。Android に依存しない。
 */
object MmdFx {
    private val obj = Regex("""(?m)^\s*Obj\[(\d+)]\s*=\s*(\S[^\r\n]*?)\s*$""")
    private val shadow = Regex("""(?m)^\s*#define\s+TEXTURE_SHADOW\s+"([^"]+)"""")

    /** emd に書かれた、材質ごとの fx の名前(PMX のフォルダからの相対パス)。none は除く。 */
    fun fxNames(emd: String): Map<Int, String> {
        val out = LinkedHashMap<Int, String>()
        for (m in obj.findAll(emd)) {
            val idx = m.groupValues[1].toIntOrNull() ?: continue
            val p = normalize(m.groupValues[2]) ?: continue
            if (p.equals("none", ignoreCase = true)) continue
            out[idx] = p
        }
        return out
    }

    /** fx の中の TEXTURE_SHADOW(fx のフォルダからの相対)を、PMX のフォルダからの相対に直す。無ければ null。 */
    fun shadowOf(fxPath: String, fxText: String): String? {
        val rel = shadow.find(fxText)?.groupValues?.get(1) ?: return null
        val dir = fxPath.substringBeforeLast('/', "")
        return normalize(if (dir.isEmpty()) rel else "$dir/$rel")
    }

    /** emd と、fx の読み出し(相対パス → 中身、無ければ null)から、材質の番号 → 影の画像。 */
    fun shadowTextures(emd: String, readFx: (String) -> String?): Map<Int, String> {
        val out = LinkedHashMap<Int, String>()
        val cache = HashMap<String, String?>()
        for ((idx, fx) in fxNames(emd)) {
            val s = cache.getOrPut(fx) { readFx(fx)?.let { shadowOf(fx, it) } } ?: continue
            out[idx] = s
        }
        return out
    }

    /** \ を / にして、「.」を除き、「..」をたどる。外に出るなら null。 */
    fun normalize(path: String): String? {
        val stack = ArrayList<String>()
        for (seg in path.replace('\\', '/').split('/')) {
            when {
                seg.isEmpty() || seg == "." -> {}
                seg == ".." -> if (stack.isEmpty()) return null else stack.removeAt(stack.size - 1)
                else -> stack.add(seg)
            }
        }
        return if (stack.isEmpty()) null else stack.joinToString("/")
    }
}