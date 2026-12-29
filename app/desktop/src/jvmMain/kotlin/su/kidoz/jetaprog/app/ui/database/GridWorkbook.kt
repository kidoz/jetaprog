package su.kidoz.jetaprog.app.ui.database

import su.kidoz.jetaprog.app.database.GRID_CHANGE_LIMIT
import su.kidoz.jetaprog.database.DatabaseQueryResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader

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
internal fun writeWorkbook(result: DatabaseQueryResult): ByteArray {
    require(result.columns.size <= 16384)
    val bytes = ByteArrayOutputStream()
    ZipOutputStream(bytes).use { zip ->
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
        writeRow(1, result.columns.map { it.label })
        result.rows.forEachIndexed { i, row -> writeRow(i + 2, row) }
        writer.write("</sheetData></worksheet>")
        writer.flush()
        zip.closeEntry()
    }
    return bytes.toByteArray()
}

private fun ZipFile.readPart(
    path: String,
    consume: (XMLStreamReader, Boolean) -> Unit,
) {
    val entry = getEntry(path) ?: error("Missing worksheet data")
    val bytes = getInputStream(entry).use { it.readNBytes(INPUT_BYTES + 1) }
    require(bytes.size <= INPUT_BYTES) { "Worksheet exceeds 8 MiB" }
    val factory =
        XMLInputFactory.newDefaultFactory().apply {
            setProperty(XMLInputFactory.SUPPORT_DTD, false)
            setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        }
    val reader = factory.createXMLStreamReader(bytes.inputStream())
    try {
        while (reader.hasNext()) {
            when (reader.next()) {
                XMLStreamConstants.DTD -> error("Document declarations are unsupported")
                XMLStreamConstants.START_ELEMENT -> consume(reader, true)
                XMLStreamConstants.END_ELEMENT -> consume(reader, false)
            }
        }
    } finally {
        reader.close()
    }
}

internal fun readWorkbook(file: File): ImportRows =
    ZipFile(file).use { zip ->
        val sheets =
            zip.entries().asSequence().filter {
                it.name.startsWith("xl/worksheets/") && it.name.endsWith(".xml")
            }
        val sheet = sheets.singleOrNull() ?: error("Choose a workbook with one data sheet")
        val shared = mutableListOf<String>()
        val text = StringBuilder()
        if (zip.getEntry("xl/sharedStrings.xml") != null) {
            zip.readPart("xl/sharedStrings.xml") { reader, start ->
                when (reader.localName) {
                    "si" -> {
                        if (start) {
                            text.clear()
                        } else {
                            require(shared.size < (GRID_CHANGE_LIMIT + 1) * MAX_FIELDS)
                            shared.add(text.toString())
                        }
                    }

                    "t" -> {
                        if (start) text.append(reader.elementText)
                    }
                }
            }
        }
        val rows = mutableListOf<List<String?>>()
        var row = mutableListOf<String?>()
        var type = ""
        var index = 0
        var characters = 0L
        zip.readPart(sheet.name) { reader, start ->
            when (reader.localName) {
                "row" -> {
                    if (start) {
                        require(rows.size <= GRID_CHANGE_LIMIT) { "Too many rows" }
                        row = mutableListOf()
                    } else {
                        if (rows.isNotEmpty()) while (row.size < rows.first().size) row.add(null)
                        rows.add(row)
                    }
                }

                "c" -> {
                    if (start) {
                        type = reader.getAttributeValue(null, "t").orEmpty()
                        val ref = reader.getAttributeValue(null, "r")?.takeWhile { it in 'A'..'Z' }
                        require(!ref.isNullOrEmpty() && ref.length <= 3)
                        index = ref.fold(0) { n, ch -> n * 26 + (ch - 'A') + 1 } - 1
                        require(index in row.size until MAX_FIELDS) { "Unsupported column range" }
                        text.clear()
                    } else {
                        while (row.size < index) row.add(null)
                        val value =
                            when (type) {
                                "s" -> shared[text.toString().toInt()]
                                "inlineStr", "str" -> text.toString()
                                "b" -> if (text.toString() == "1") "true" else "false"
                                "e" -> error("Resolve spreadsheet errors before importing")
                                else -> text.toString().ifEmpty { null }
                            }
                        characters += value?.length ?: 0
                        require(characters <= INPUT_BYTES) { "Worksheet data exceeds the import limit" }
                        row.add(value)
                    }
                }

                "f" -> {
                    error("Paste formulas as values before importing")
                }

                "t", "v" -> {
                    if (start) text.append(reader.elementText)
                }
            }
        }
        ImportRows(rows.firstOrNull().orEmpty().map { it.orEmpty() }, rows.drop(1))
    }
