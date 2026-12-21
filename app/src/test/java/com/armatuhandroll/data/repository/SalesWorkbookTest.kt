package com.armatuhandroll.data.repository

import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test

class SalesWorkbookTest {
    @Test fun totalsAreNumericAndNamesCannotBecomeExcelFormulas() {
        val report = SalesReport("2026-12-01", "2026-12-07", 4500, 4500, 0, 0, "rev", "", false,
            mapOf("A&B" to 1), listOf(Sale("=1+2", "2026-12-02", "transfer", 4500, "A&B <1>")))
        val buffer = ByteArrayOutputStream()
        report.exportExcel(buffer)
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val parts = ZipInputStream(buffer.toByteArray().inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to xml.parse(zip.readBytes().inputStream()) }
        }
        assertEquals(6, parts.size)
        val payments = parts.getValue("xl/worksheets/sheet2.xml")
        assertEquals(0, payments.getElementsByTagName("f").length)
        assertEquals("4500", payments.getElementsByTagName("v").item(0).textContent)
        assertEquals("=1+2", payments.getElementsByTagName("t").item(5).textContent)
        assertEquals("A&B <1>", payments.getElementsByTagName("t").item(8).textContent)
    }
}
