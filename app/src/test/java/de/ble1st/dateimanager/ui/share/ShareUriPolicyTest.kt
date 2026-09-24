package de.ble1st.dateimanager.ui.share

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareUriPolicyTest {

    private val own = setOf("de.ble1st.dateimanager.fileprovider")

    @Test
    fun `content-URI einer fremden App wird angenommen`() {
        assertTrue(ShareUriPolicy.isAcceptable("content", "com.example.provider", own))
    }

    @Test
    fun `file-URIs werden abgelehnt`() {
        assertFalse(ShareUriPolicy.isAcceptable("file", null, own))
        assertFalse(ShareUriPolicy.isAcceptable("file", "", own))
    }

    @Test
    fun `eigene Authority wird abgelehnt`() {
        assertFalse(ShareUriPolicy.isAcceptable("content", "de.ble1st.dateimanager.fileprovider", own))
    }

    @Test
    fun `fehlende Authority oder Schema wird abgelehnt`() {
        assertFalse(ShareUriPolicy.isAcceptable("content", null, own))
        assertFalse(ShareUriPolicy.isAcceptable(null, "com.example.provider", own))
        assertFalse(ShareUriPolicy.isAcceptable("http", "example.com", own))
    }
}
