package dev.hacompanion.panel

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Who may erase a panel's pairing, and who watches the heartbeat.
 *
 * The wiring runs through an Activity, which cannot be exercised on the
 * JVM, so this asserts on the source so that a later refactor cannot quietly
 * bring back an unpairing on a bare 401 or drop the stall check.
 */
class ReconnectWiringTest {

    private fun source(name: String) =
        File("src/main/java/dev/hacompanion/panel/$name").readText()

    @Test
    fun `a websocket 401 is retried, not treated as a revocation`() {
        val client = source("PanelApiClient.kt")
        assertFalse("PanelApiClient still reports AUTH_FAILED", client.contains("ConnectionPhase.AUTH_FAILED"))
        assertFalse(
            "MainActivity still unpairs on AUTH_FAILED",
            source("MainActivity.kt").contains("ConnectionPhase.AUTH_FAILED) handlePairingRevoked()"),
        )
    }

    @Test
    fun `the periodic tick restarts a stalled heartbeat`() {
        val activity = source("MainActivity.kt")
        assertTrue("MainActivity no longer checks the heartbeat", activity.contains("checkHeartbeat()"))
        assertTrue("MainActivity no longer asks whether it stalled", activity.contains(".stalled("))
    }

    @Test
    fun `the heartbeat has a ceiling on every call`() {
        assertTrue(source("PanelSyncClient.kt").contains("callTimeout(30, TimeUnit.SECONDS)"))
    }

    /**
     * A process that dies between switching WiFi off and on again — a crash,
     * or the updater installing a new APK — would otherwise leave the radio
     * off for good, since the next process cannot tell that apart from a
     * person's choice. The intent is written down first and honoured on start.
     */
    @Test
    fun `an interrupted toggle is finished when the app starts`() {
        val watch = source("LinkWatch.kt")
        assertTrue("LinkWatch no longer persists the toggle", watch.contains(".commit()"))
        assertTrue("LinkWatch no longer recovers an interrupted toggle", watch.contains("fun recoverInterruptedToggle"))
        assertTrue(
            "MainActivity no longer recovers an interrupted toggle on start",
            source("MainActivity.kt").contains("linkWatch.recoverInterruptedToggle()"),
        )
    }

    /** A freshly paired panel has no layout yet and must still rejoin a lost network. */
    @Test
    fun `the link is watched with the defaults before any layout arrives`() {
        assertTrue(source("MainActivity.kt").contains("layoutStore.loadOrNull() ?: DashboardLayout.default()"))
    }
}
