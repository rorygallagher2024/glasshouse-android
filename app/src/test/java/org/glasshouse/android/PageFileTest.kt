package org.glasshouse.android

import org.junit.Assert.assertEquals
import org.junit.Test

class PageFileTest {

    private fun file(name: String, type: String = "") = PageFile(name, type, ByteArray(0))

    @Test
    fun keepsTheDashboardsNames() {
        assertEquals("glasshouse-backup-OLED42C24LA-2026-12-22.json",
            file("glasshouse-backup-OLED42C24LA-2026-12-22.json").name)
    }

    @Test
    fun takesOutWhatAFileNameCannotHold() {
        assertEquals("-etc-hosts", file("../etc/hosts").name)
        assertEquals("a-b.txt", file("a:\n*b.txt").name)
        assertEquals("glasshouse", file(" ").name)
    }

    @Test
    fun typeIsWithoutItsParameters() {
        assertEquals("text/plain", file("a.txt", "text/plain;charset=utf-8").type)
        assertEquals("application/json", file("a.json", "application/json").type)
        assertEquals("application/octet-stream", file("a", "").type)
        assertEquals("application/octet-stream", file("a", "nonsense").type)
    }
}
