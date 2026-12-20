package local.filemanager

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SameTargetTest {
    private val fs = LocalFs
    private fun item(n: String) = FileItem("/m/$n", n, false, 100L, 0L)
    private val files = listOf(item("a.mp4"), item("b.mp4"), item("c.mp4"))

    @Test
    fun 同じ一覧で同じファイルなら_入れ物が違っても同じ() {
        val old = FmViewModel.ViewerRequest(fs, files, 0)
        val again = FmViewModel.ViewerRequest(fs, files.map { item(it.name) }, 0)
        assertTrue(sameViewerTarget(old, again, "/m/a.mp4"))
    }

    @Test
    fun 再生中のファイルと違うファイルを開くなら_別物() {
        val old = FmViewModel.ViewerRequest(fs, files, 0)
        assertFalse(sameViewerTarget(old, FmViewModel.ViewerRequest(fs, files, 1), "/m/a.mp4"))
        // 次の曲に進んだあとで、その曲を開き直したときは同じ
        assertTrue(sameViewerTarget(old, FmViewModel.ViewerRequest(fs, files, 1), "/m/b.mp4"))
    }

    @Test
    fun 一覧が違う_再生が無いときは別物() {
        val old = FmViewModel.ViewerRequest(fs, files, 0)
        assertFalse(sameViewerTarget(old, FmViewModel.ViewerRequest(fs, files.take(2), 0), "/m/a.mp4"))
        assertFalse(sameViewerTarget(null, old, "/m/a.mp4"))
        assertFalse(sameViewerTarget(old, old, null))
    }
}
