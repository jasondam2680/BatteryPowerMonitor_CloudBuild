package com.jasondam.batterypowermonitor.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/** Unit test cho csvEsc — escape CSV theo RFC 4180 (domain). */
class CsvUtilsTest {

    @Test
    fun `plain string is wrapped in quotes`() {
        assertEquals("\"abc\"", csvEsc("abc"))
        assertEquals("\"1. Phổ thông\"", csvEsc("1. Phổ thông"))
    }

    @Test
    fun `inner quotes are doubled`() {
        assertEquals("\"a\"\"b\"", csvEsc("a\"b"))
        assertEquals("\"\"\"\"", csvEsc("\""))
    }

    @Test
    fun `empty string becomes empty quotes`() {
        assertEquals("\"\"", csvEsc(""))
    }

    @Test
    fun `comma inside value stays inside quotes`() {
        assertEquals("\"a,b\"", csvEsc("a,b"))
    }
}
