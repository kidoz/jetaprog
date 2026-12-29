package su.kidoz.jetaprog.app.database

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val SCHEMA = "http://schemas.openxmlformats.org"
private const val OFFICE = "$SCHEMA/officeDocument/2006/relationships"
private const val SHEET = "$SCHEMA/spreadsheetml/2006/main"
private const val PACKAGE = "$SCHEMA/package/2006"
private const val MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml"

private fun letters(column: Int): String =
    if (column < 26) ('A' + column).toString() else letters(column / 26 - 1) + ('A' + column % 26)

private fun String.cellXml(): String {
    require(length <= 32767 && none { it < ' ' && it != '\t' && it != '\r' && it != '\n' }) {
        "A value cannot be represented in an Excel cell"
    }
    return replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\r", "&#13;")
}

/** A single data-only sheet. Text stays literal, including formula-like input. */
internal suspend fun writeWorkbook(
    stream: OutputStream,
    columns: List<String>,
    produce: RowProducer,
) {
    require(columns.size <= 16384)
    ZipOutputStream(stream).use { zip ->
        fun part(
            path: String,
            data: String,
        ) {
            zip.putNextEntry(ZipEntry(path))
            zip.write(data.toByteArray())
            zip.closeEntry()
        }
        part(
            "[Content_Types].xml",
            """
            <Types xmlns="$PACKAGE/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Override PartName="/xl/workbook.xml" ContentType="$MIME.sheet.main+xml"/>
              <Override PartName="/xl/worksheets/sheet1.xml" ContentType="$MIME.worksheet+xml"/>
            </Types>
            """.trimIndent(),
        )
        part(
            "_rels/.rels",
            """
            <Relationships xmlns="$PACKAGE/relationships">
              <Relationship Id="rId1" Type="$OFFICE/officeDocument" Target="xl/workbook.xml"/>
            </Relationships>
            """.trimIndent(),
        )
        part(
            "xl/workbook.xml",
            """
            <workbook xmlns="$SHEET" xmlns:r="$OFFICE">
              <sheets><sheet name="Results" sheetId="1" r:id="rId1"/></sheets>
            </workbook>
            """.trimIndent(),
        )
        part(
            "xl/_rels/workbook.xml.rels",
            """
            <Relationships xmlns="$PACKAGE/relationships">
              <Relationship Id="rId1" Type="$OFFICE/worksheet" Target="worksheets/sheet1.xml"/>
            </Relationships>
            """.trimIndent(),
        )
        zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
        val writer = zip.bufferedWriter()
        writer.write("""<worksheet xmlns="$SHEET"><sheetData>""")

        fun writeRow(
            row: Int,
            cells: List<String?>,
        ) {
            writer.write("""<row r="$row">""")
            cells.forEachIndexed { index, value ->
                if (value != null) {
                    val ref = letters(index) + row
                    writer.write("""<c r="$ref" t="inlineStr"><is><t xml:space="preserve">""")
                    writer.write(value.cellXml())
                    writer.write("</t></is></c>")
                }
            }
            writer.write("</row>")
        }
        writeRow(1, columns)
        var index = 1
        produce { row ->
            require(index < 1_048_576) { "A worksheet holds up to 1,048,575 data rows. Use CSV or JSON." }
            writeRow(++index, row)
        }
        writer.write("</sheetData></worksheet>")
        writer.flush()
        zip.closeEntry()
    }
}
