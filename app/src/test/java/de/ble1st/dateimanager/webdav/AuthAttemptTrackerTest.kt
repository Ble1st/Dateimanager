package de.ble1st.dateimanager.webdav

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthAttemptTrackerTest {

    @Test
    fun `laesst eine IP ohne Fehlversuche zu`() {
        val tracker = AuthAttemptTracker()
        assertFalse(tracker.isBlocked("10.0.0.1"))
    }

    @Test
    fun `sperrt eine IP nach zu vielen Fehlversuchen`() {
        val tracker = AuthAttemptTracker()
        repeat(AuthAttemptTracker.MAX_FAILED_ATTEMPTS) { tracker.recordFailure("10.0.0.2") }
        assertTrue(tracker.isBlocked("10.0.0.2"))
    }

    @Test
    fun `andere IPs bleiben von einer Sperre unberuehrt`() {
        val tracker = AuthAttemptTracker()
        repeat(AuthAttemptTracker.MAX_FAILED_ATTEMPTS) { tracker.recordFailure("10.0.0.3") }
        assertFalse(tracker.isBlocked("10.0.0.4"))
    }

    @Test
    fun `ein Erfolg setzt den Fehlversuchszaehler zurueck`() {
        val tracker = AuthAttemptTracker()
        repeat(AuthAttemptTracker.MAX_FAILED_ATTEMPTS - 1) { tracker.recordFailure("10.0.0.5") }
        tracker.recordSuccess("10.0.0.5")
        tracker.recordFailure("10.0.0.5")
        assertFalse(tracker.isBlocked("10.0.0.5"))
    }
}
