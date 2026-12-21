package com.armatuhandroll.data.repository

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val SHEET_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
private const val DOC_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val PKG_REL = "http://schemas.openxmlformats.org/package/2006/relationships"

// Text is always an inline string, including order numbers beginning with a formula character.
internal fun SalesReport.exportExcel(output: OutputStream) {
    ZipOutputStream(output.buffered()).use { zip ->
        fun emit(xml: String) = zip.write(xml.toByteArray(Charsets.UTF_8))
        fun part(name: String, xml: String) {
            zip.putNextEntry(ZipEntry(name))
            emit(xml)
            zip.closeEntry()
        }
        part("[Content_Types].xml", """
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
              <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
              <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
            </Types>
        """.trimIndent())
        part("_rels/.rels", """<Relationships xmlns="$PKG_REL">
            <Relationship Id="rId1" Type="$DOC_REL/officeDocument" Target="xl/workbook.xml"/>
            </Relationships>""")
        part("xl/workbook.xml", """<workbook xmlns="$SHEET_NS" xmlns:r="$DOC_REL"><sheets>
            <sheet name="Resumen" sheetId="1" r:id="rId1"/>
            <sheet name="Pagos" sheetId="2" r:id="rId2"/>
            </sheets></workbook>""")
        part("xl/_rels/workbook.xml.rels", """<Relationships xmlns="$PKG_REL">
            <Relationship Id="rId1" Type="$DOC_REL/worksheet" Target="worksheets/sheet1.xml"/>
            <Relationship Id="rId2" Type="$DOC_REL/worksheet" Target="worksheets/sheet2.xml"/>
            </Relationships>""")
        var index = 0
        fun beginSheet(sheet: Int) {
            index = 0
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet$sheet.xml"))
            emit("""<worksheet xmlns="$SHEET_NS"><cols>
                <col min="1" max="1" width="36" customWidth="1"/>
                <col min="2" max="4" width="23" customWidth="1"/>
                <col min="5" max="5" width="75" customWidth="1"/>
                </cols><sheetData>""")
        }
        fun row(vararg cells: Any) {
            index++
            emit("""<row r="$index">""")
            cells.forEachIndexed { col, cell ->
                val ref = ('A' + col).toString() + index
                if (cell is Number) emit("""<c r="$ref"><v>$cell</v></c>""")
                else {
                    val value = cell.toString().filter { it >= ' ' || it == '\n' }.take(32767)
                        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    emit("""<c r="$ref" t="inlineStr"><is><t xml:space="preserve">$value</t></is></c>""")
                }
            }
            emit("</row>")
        }
        fun finishSheet() {
            emit("</sheetData></worksheet>")
            zip.closeEntry()
        }
        beginSheet(1)
        row("Arma Tu Handroll", range)
        row("Pagos confirmados", sales.size)
        row("Total en pesos", amount)
        row("Transferencias", transfer)
        row("Efectivo", cash)
        row("Webpay histórico", webpay)
        if (closedAt.isNotBlank()) row("Cierre", closedAt)
        row("Producto", "Unidades")
        products.entries.sortedByDescending { it.value }.forEach { row(it.key, it.value) }
        finishSheet()
        beginSheet(2)
        row("Pedido", "Fecha y hora", "Método", "Monto CLP", "Productos")
        sales.forEach { row(it.number, it.date, it.methodLabel, it.amount, it.products) }
        finishSheet()
    }
}
