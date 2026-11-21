package xyz.her3.enco.device.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ShellCallGateTest {
    @Test
    fun waitingCallTimesOutAndGateCanBeReused() {
        val gate = ShellCallGate(waitTimeoutMs = 20)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker =
            Thread {
                gate.call {
                    entered.countDown()
                    release.await()
                }
            }
        worker.start()
        try {
            assertTrue(entered.await(1, TimeUnit.SECONDS))
            val error = runCatching { gate.call { "second" } }.exceptionOrNull()
            assertTrue(error is ShellCallTimeoutException)
        } finally {
            release.countDown()
            worker.join(1_000)
        }

        assertFalse(worker.isAlive)
        assertEquals("next", gate.call { "next" })
    }

    @Test
    fun actionFailureDoesNotLeaveTheGateLocked() {
        val gate = ShellCallGate(waitTimeoutMs = 20)

        runCatching { gate.call { error("test failure") } }

        assertEquals("next", gate.call { "next" })
    }
}
