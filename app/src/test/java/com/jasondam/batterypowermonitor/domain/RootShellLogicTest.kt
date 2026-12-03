package com.jasondam.batterypowermonitor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit test cho logic shell Root (v3.9.1): bắt tay UID 0 + backoff. */
class RootShellLogicTest {

    @Test
    fun `handshake ok with id -u output 0`() {
        assertEquals(RootHandshakeResult.OK, parseRootHandshake("0\nBPM_SHELL_OK"))
    }

    @Test
    fun `handshake ok tolerates whitespace and CRLF`() {
        assertEquals(RootHandshakeResult.OK, parseRootHandshake("  0  \r\n\r\nBPM_SHELL_OK\r\n"))
    }

    @Test
    fun `handshake ok with full id output`() {
        assertEquals(
            RootHandshakeResult.OK,
            parseRootHandshake("uid=0(root) gid=0(root) groups=0(root) context=u:r:su:s0\nBPM_SHELL_OK")
        )
    }

    @Test
    fun `handshake not uid0 when shell runs as app or shell uid`() {
        assertEquals(RootHandshakeResult.NOT_UID0, parseRootHandshake("10234\nBPM_SHELL_OK"))
        assertEquals(RootHandshakeResult.NOT_UID0, parseRootHandshake("2000\nBPM_SHELL_OK"))
        assertEquals(RootHandshakeResult.NOT_UID0, parseRootHandshake("uid=2000(shell)\nBPM_SHELL_OK"))
        // "10" chứa ký tự 0 nhưng không phải UID 0.
        assertEquals(RootHandshakeResult.NOT_UID0, parseRootHandshake("10\nBPM_SHELL_OK"))
    }

    @Test
    fun `handshake no response without marker`() {
        assertEquals(RootHandshakeResult.NO_RESPONSE, parseRootHandshake(""))
        assertEquals(RootHandshakeResult.NO_RESPONSE, parseRootHandshake("0"))
        assertEquals(RootHandshakeResult.NO_RESPONSE, parseRootHandshake("Permission denied"))
    }

    @Test
    fun `backoff grows 5s 10s then caps at 30s`() {
        assertEquals(0L, rootRetryBackoffMs(0))
        assertEquals(0L, rootRetryBackoffMs(-1))
        assertEquals(5_000L, rootRetryBackoffMs(1))
        assertEquals(10_000L, rootRetryBackoffMs(2))
        assertEquals(30_000L, rootRetryBackoffMs(3))
        assertEquals(30_000L, rootRetryBackoffMs(50))
    }

    @Test
    fun `su candidates try PATH su first and have no duplicates`() {
        assertEquals("su", SU_CANDIDATES.first())
        assertEquals(SU_CANDIDATES.size, SU_CANDIDATES.toSet().size)
        assertTrue(SU_CANDIDATES.contains("/system/bin/su"))
    }
}
