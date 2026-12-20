package local.filemanager

import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 動作の記録のファイルの置き場。起動 1 回(記録を始めるたび)につき 1 つのファイルを作り、新しい順に最大 [maxRuns] 回分を残す。
 * 1 つのファイルは、最大 [maxLines] 行まで(超えたら古い行から捨てる)。Android に依存しないので PC のテストで確かめる。
 */
internal class LogStore(private val dir: File, val maxRuns: Int = 50, val maxLines: Int = 10_000) {
    private var cur: File? = null
    private var out: BufferedWriter? = null
    private var count = 0

    /** 新しい記録のファイルを始める(前のファイルは閉じる)。古い分は、[maxRuns] 回を超えたら消す。 */
    @Synchronized
    fun begin(now: Long = System.currentTimeMillis()): File {
        closeWriter()
        dir.mkdirs()
        val base = "run_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))
        var f = File(dir, "$base.txt")
        var n = 1
        while (f.exists()) f = File(dir, "${base}_${n++}.txt")
        f.createNewFile()
        cur = f
        count = 0
        out = BufferedWriter(FileWriter(f, true))
        prune()
        return f
    }

    @Synchronized
    fun current(): File? = cur

    /** 1 行(または、改行を含む 1 件)を足す。書いたらすぐ、ファイルに出す(落ちる直前の分も残る)。 */
    @Synchronized
    fun append(text: String) {
        val w = out ?: return
        runCatching {
            w.write(text)
            w.write("\n")
            w.flush()
            count += 1 + text.count { it == '\n' }
            if (count > maxLines + maxLines / 10) trim()
        }
    }

    /** 古い行から捨てて、[maxLines] 行にする。 */
    private fun trim() {
        val f = cur ?: return
        closeWriter()
        try {
            val keep = f.readLines().takeLast(maxLines)
            f.writeText(keep.joinToString("\n") + "\n")
            count = keep.size
        } finally {
            // 切り詰めに失敗しても、書き出しは続ける(ここで閉じたままにすると、以後の記録が全部消える)
            out = runCatching { BufferedWriter(FileWriter(f, true)) }.getOrNull()
        }
    }

    private fun prune() {
        val all = runs()
        for (f in all.drop(maxRuns)) runCatching { f.delete() }
    }

    /** 記録のファイル(新しい順。いま書いている分も含む)。 */
    @Synchronized
    fun runs(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.startsWith("run_") && f.name.endsWith(".txt") }.orEmpty().sortedByDescending { it.name }

    /** 記録を全部消す。いま書いているファイルは、空にして使い続ける。 */
    @Synchronized
    fun clearAll() {
        val c = cur
        for (f in runs()) if (f != c) runCatching { f.delete() }
        if (c != null) {
            closeWriter()
            runCatching { c.writeText("") }
            count = 0
            out = runCatching { BufferedWriter(FileWriter(c, true)) }.getOrNull()
        }
    }

    @Synchronized
    fun close() = closeWriter()

    private fun closeWriter() {
        runCatching { out?.close() }
        out = null
    }
}
