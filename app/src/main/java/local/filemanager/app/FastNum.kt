package local.filemanager

private val POW10 = doubleArrayOf(
    1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10, 1e11,
    1e12, 1e13, 1e14, 1e15, 1e16, 1e17, 1e18, 1e19, 1e20, 1e21, 1e22,
)

/**
 * [toDoubleOrNull] と同じ答えを返す、速い版。Kotlin の標準は、読む前に毎回、正規表現で形を調べるので遅い
 * (DXF・OBJ・Excel のように数値が何十万も出てくる読み込みで、時間の大半になっていた)。
 * 「-12.345」のような素直な小数(有効な桁が 15 まで)だけをここで読み、指数・空白・NaN・桁が多いものなどは、標準の関数に任せる。
 * 15 桁までの整数を 10 の累乗(22 まで)で割るので、結果は正しく丸められる(Clinger の方法)。
 */
internal fun String.toDoubleFast(): Double? {
    val n = length
    if (n == 0) return null
    var i = 0
    var neg = false
    val c0 = this[0]
    if (c0 == '-') { neg = true; i = 1 } else if (c0 == '+') i = 1
    var mant = 0L
    var digits = 0
    var scale = 0
    var dot = false
    while (i < n) {
        val c = this[i]
        if (c in '0'..'9') {
            if (++digits > 15) return toDoubleOrNull()
            mant = mant * 10 + (c - '0')
            if (dot) scale++
        } else if (c == '.' && !dot) {
            dot = true
        } else {
            return toDoubleOrNull()
        }
        i++
    }
    if (digits == 0) return toDoubleOrNull()
    var v = mant.toDouble()
    if (scale > 0) v /= POW10[scale]
    return if (neg) -v else v
}

/** text の [from, to) を整数として読む(前後の空白は無視)。[String.toIntOrNull] と同じ答えで、文字列を切り出さない。読めなければ null。 */
internal fun intInRange(text: String, from: Int, to: Int): Int? {
    var a = from
    var b = to
    while (a < b && text[a] <= ' ') a++
    while (b > a && text[b - 1] <= ' ') b--
    if (a >= b) return null
    var neg = false
    if (text[a] == '-') { neg = true; a++ } else if (text[a] == '+') a++
    if (a >= b) return null
    var v = 0L
    while (a < b) {
        val c = text[a]
        if (c !in '0'..'9') return null
        v = v * 10 + (c - '0')
        if (v > 2147483648L) return null
        a++
    }
    if (neg) v = -v
    return if (v in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) v.toInt() else null
}
