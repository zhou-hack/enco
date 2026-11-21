package xyz.her3.enco.device.shizuku

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuServiceRecoveryTest {
    @Test
    fun invalidationRejectsThePreviousServiceGeneration() {
        val generations = ServiceGeneration()
        val stale = generations.current()

        val current = generations.invalidate()

        assertTrue(generations.isCurrent(current))
        assertFalse(generations.isCurrent(stale))
    }

    @Test
    fun connectedServiceDoesNotTriggerRefresh() =
        runBlocking {
            var refreshes = 0

            val service =
                awaitServiceAfterRefresh(
                    current = { "ready" },
                    refresh = { refreshes++ },
                    timeoutMs = 10,
                )

            assertEquals("ready", service)
            assertEquals(0, refreshes)
        }

    @Test
    fun oneRefreshWaitsUntilServiceBecomesAvailable() =
        runBlocking {
            var refreshes = 0
            var reads = 0

            val service =
                awaitServiceAfterRefresh(
                    current = {
                        reads++
                        if (reads >= 3) "ready" else null
                    },
                    refresh = { refreshes++ },
                    timeoutMs = 500,
                )

            assertEquals("ready", service)
            assertEquals(1, refreshes)
        }

    @Test
    fun unavailableServiceReturnsWithinDeadlineAfterOneRefresh() =
        runBlocking {
            var refreshes = 0

            val service =
                awaitServiceAfterRefresh<String>(
                    current = { null },
                    refresh = { refreshes++ },
                    timeoutMs = 10,
                )

            assertNull(service)
            assertEquals(1, refreshes)
        }
}
