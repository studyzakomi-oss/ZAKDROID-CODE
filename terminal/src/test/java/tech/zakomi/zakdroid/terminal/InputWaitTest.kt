package tech.zakomi.zakdroid.terminal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputWaitTest {
    @Test
    fun `a running program quiet for 3 seconds is probably waiting for input`() {
        assertFalse(InputWait.isWaiting(ShellSpec.Kind.Run, running = true, lastOutputAt = 1_000, now = 3_999))
        assertTrue(InputWait.isWaiting(ShellSpec.Kind.Run, running = true, lastOutputAt = 1_000, now = 4_000))
    }

    @Test
    fun `finished programs and shells never show the hint`() {
        assertFalse(InputWait.isWaiting(ShellSpec.Kind.Run, running = false, lastOutputAt = 0, now = 60_000))
        assertFalse(InputWait.isWaiting(ShellSpec.Kind.Shell, running = true, lastOutputAt = 0, now = 60_000))
    }
}
