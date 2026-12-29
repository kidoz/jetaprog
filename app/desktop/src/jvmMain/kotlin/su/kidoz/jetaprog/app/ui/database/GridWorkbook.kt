package su.kidoz.jetaprog.app.ui.database

import su.kidoz.jetaprog.app.database.IMPORT_CELLS
import su.kidoz.jetaprog.app.database.IMPORT_ROWS
import java.io.File
import java.util.zip.ZipFile
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader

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
                            require(shared.size < IMPORT_CELLS + MAX_FIELDS)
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
                        require(rows.size <= IMPORT_ROWS && rows.size * row.size <= IMPORT_CELLS) { "Too many rows" }
                        row = mutableListOf()
                    } else {
                        if (rows.isNotEmpty()) while (row.size < rows.first().size) row.add(null)
                        require(rows.size * row.size <= IMPORT_CELLS) { "Import up to $IMPORT_CELLS cells" }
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
