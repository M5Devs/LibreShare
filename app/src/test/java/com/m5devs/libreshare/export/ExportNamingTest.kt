package com.m5devs.libreshare.export

import org.junit.Assert.assertEquals
import org.junit.Test

class ExportNamingTest {

    @Test
    fun keepsNameWhenFree() {
        assertEquals("report.txt", ExportNaming.uniqueName("report.txt", emptySet()))
    }

    @Test
    fun addsCounterBeforeExtension() {
        assertEquals("report (1).txt", ExportNaming.uniqueName("report.txt", setOf("report.txt")))
    }

    @Test
    fun skipsTakenCounters() {
        assertEquals(
            "report (2).txt",
            ExportNaming.uniqueName("report.txt", setOf("report.txt", "report (1).txt")),
        )
    }

    @Test
    fun comparesCaseInsensitively() {
        assertEquals("Report (1).TXT", ExportNaming.uniqueName("Report.TXT", setOf("report.txt")))
    }

    @Test
    fun handlesNamesWithoutExtension() {
        assertEquals("notes (1)", ExportNaming.uniqueName("notes", setOf("notes")))
    }

    @Test
    fun handlesOnlyTheLastExtension() {
        assertEquals(
            "archive.tar (1).gz",
            ExportNaming.uniqueName("archive.tar.gz", setOf("archive.tar.gz")),
        )
    }

    @Test
    fun keepsLeadingDotNames() {
        assertEquals(".env (1)", ExportNaming.uniqueName(".env", setOf(".env")))
    }

    @Test
    fun fallsBackForBlankNames() {
        assertEquals("file", ExportNaming.uniqueName("   ", emptySet()))
        assertEquals("file (1)", ExportNaming.uniqueName("", setOf("file")))
        assertEquals("file", ExportNaming.uniqueName("..", emptySet()))
    }

    @Test
    fun stripsPathComponents() {
        assertEquals("passwd", ExportNaming.uniqueName("../../etc/passwd", emptySet()))
        assertEquals("evil.txt", ExportNaming.uniqueName("..\\evil.txt", emptySet()))
    }
}
