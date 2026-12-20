package local.filemanager

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterruptCauseTest {
    @Test
    fun 包まれたInterruptedExceptionも見つける() {
        // ログにあった形: SMBRuntimeException → TransportException → ExecutionException → SMBRuntimeException → InterruptedException
        val e = RuntimeException("a", java.io.IOException("b", java.util.concurrent.ExecutionException(RuntimeException("c", InterruptedException()))))
        assertTrue(causedByInterrupt(e))
        assertTrue(causedByInterrupt(java.io.InterruptedIOException()))
    }

    @Test
    fun 普通の通信エラーは対象外() {
        assertFalse(causedByInterrupt(java.io.IOException("reset", RuntimeException("x"))))
        assertFalse(causedByInterrupt(RuntimeException()))
    }
}
