package local.filemanager

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashSurviveTest {
    @Test
    fun `文字選択の既知の例外は画面のスレッドなら続ける`() {
        assertTrue(CrashLog.survivable("main", IllegalStateException("SelectionLayout must not be empty.")))
    }

    @Test
    fun `原因の中にあっても続ける`() {
        assertTrue(CrashLog.survivable("main", RuntimeException("wrap", IllegalStateException("SelectionLayout must not be empty."))))
    }

    @Test
    fun `ほかの例外・ほかのスレッドは続けない`() {
        assertFalse(CrashLog.survivable("main", IllegalStateException("something else")))
        assertFalse(CrashLog.survivable("main", NullPointerException()))
        assertFalse(CrashLog.survivable("DefaultDispatch", IllegalStateException("SelectionLayout must not be empty.")))
    }
}
