package su.kidoz.jetaprog.app.navigation

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.UsageKind
import su.kidoz.jetaprog.editor.navigation.index.IndexedSymbol
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.UTFDataFormatException
import java.util.concurrent.atomic.AtomicReferenceArray

/** Bounded to this index. A collision only loses sharing, never changes the spelling. */
internal class ScriptNames {
    private val slots by lazy { AtomicReferenceArray<String>(16384) }

    fun share(name: String): String {
        if (name.length > 64) return name
        val table = slots
        val index = name.hashCode() and (table.length() - 1)
        val old = table[index]
        if (old != null && old == name) return old
        table.set(index, name)
        return name
    }
}

internal const val MAX_RECORD_BYTES = 2 * 1024 * 1024

/** Disk declarations share the workspace index's symbols and never become script graph nodes. */
internal class SymbolRecord(
    val key: String,
    val symbols: List<IndexedSymbol>,
)

/** One reusable buffer per archive write. Oversized records are parsed from source on reopen. */
internal class ScriptRecordWriter : ByteArrayOutputStream() {
    private val output = DataOutputStream(this)

    override fun write(b: Int) {
        if (count == MAX_RECORD_BYTES) throw UTFDataFormatException()
        super.write(b)
    }

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) {
        if (len > MAX_RECORD_BYTES - count) throw UTFDataFormatException()
        super.write(b, off, len)
    }

    fun encode(file: ScriptFile): Boolean = encode { writeRecord(file) }

    fun encode(record: SymbolRecord): Boolean =
        encode {
            writeInt(record.symbols.size)
            val path = record.symbols.firstOrNull()?.filePath
            if (path != null) writeUTF(path)
            for (symbol in record.symbols) {
                require(symbol.filePath == path)
                writeSymbol(symbol)
            }
        }

    private inline fun encode(writeRecord: DataOutputStream.() -> Unit): Boolean {
        reset()
        return try {
            output.writeRecord()
            true
        } catch (_: UTFDataFormatException) {
            false
        }
    }
}

// Enum order is part of the archive version. Keep the two halves together when adding syntax facts.
private fun DataOutputStream.writeRecord(file: ScriptFile) {
    writeInt(file.declarations.size)
    val path =
        file.declarations
            .firstOrNull()
            ?.symbol
            ?.filePath
    if (path != null) writeUTF(path)
    for (declaration in file.declarations) {
        require(declaration.symbol.filePath == path)
        writeDeclaration(declaration)
    }
    writeInt(file.imports.size)
    for (item in file.imports) {
        writeUTF(item.module)
        writeUTF(item.original)
        writeUTF(item.local)
        writeBoolean(item.reexport)
        writeInt(item.namespaceOffset ?: -1)
    }
    writeInt(file.uses.size)
    for (use in file.uses) {
        writeUTF(use.name)
        writeInt(use.position.line)
        writeInt(use.position.column)
        writeInt(use.owner)
        writeByte(use.kind.ordinal)
        writeOptional(use.receiver)
        writeInt(use.localTarget)
        writeByte(use.form.ordinal)
    }
    writeInt(file.constructedResults.size)
    for ((offset, type) in file.constructedResults) {
        writeInt(offset)
        writeUTF(type)
    }
    writeInt(file.aliases.size)
    for ((offset, use) in file.aliases) {
        writeInt(offset)
        writeInt(use)
    }
}

private fun DataOutputStream.writeOptional(value: String?) {
    writeBoolean(value != null)
    if (value != null) writeUTF(value)
}

private fun DataOutputStream.writeSymbol(symbol: IndexedSymbol) {
    writeUTF(symbol.name)
    writeUTF(symbol.qualifiedName)
    writeByte(symbol.kind.ordinal)
    writeInt(symbol.offset)
    writeInt(symbol.nameLength)
    writeInt(symbol.line)
    writeInt(symbol.column)
    writeOptional(symbol.containerName)
    writeOptional(symbol.signature)
    writeUTF(symbol.languageId)
}

private fun DataOutputStream.writeDeclaration(declaration: ScriptDeclaration) {
    val symbol = declaration.symbol
    writeSymbol(symbol)
    writeInt(declaration.owner)
    writeInt(declaration.bases.size)
    for (base in declaration.bases) writeUTF(base)
    writeInt(declaration.parameters.size)
    for ((name, parameter) in declaration.parameters) {
        writeUTF(name)
        writeInt(parameter.offset)
        writeInt(parameter.position.line)
        writeInt(parameter.position.column)
    }
    writeBoolean(declaration.exported)
    writeBoolean(declaration.defaultExport)
    writeBoolean(declaration.static)
    writeInt(declaration.receiverTypes.size)
    for ((name, type) in declaration.receiverTypes) {
        writeUTF(name)
        writeUTF(type)
    }
    writeBoolean(declaration.fromCall)
    if (symbol.languageId == "python" && symbol.kind == NavigationSymbolKind.CLASS) {
        writeBoolean(declaration.incompleteBases)
    }
}

/** Input is one size- and CRC-checked ZIP entry. Bound collection lengths before allocating. */
internal class ScriptRecordReader(
    bytes: ByteArray,
    private val names: ScriptNames,
) : DataInputStream(bytes.inputStream()) {
    private fun count(minimumBytes: Int): Int = readInt().also { require(it in 0..available() / minimumBytes) }

    private fun name(): String = names.share(readUTF())

    private fun optional(): String? = if (readBoolean()) name() else null

    private fun position() = TextPosition(readInt(), readInt())

    private fun offset(): Int? = readInt().takeUnless { it == -1 }

    private inline fun <T> items(
        size: Int,
        readItem: () -> T,
    ): List<T> = if (size == 0) emptyList() else List(size) { readItem() }

    private inline fun <K, V> mapping(
        minimumBytes: Int,
        readEntry: MutableMap<K, V>.() -> Unit,
    ): Map<K, V> {
        val size = count(minimumBytes)
        if (size == 0) return emptyMap()
        val result = LinkedHashMap<K, V>(size)
        repeat(size) { result.readEntry() }
        return result
    }

    fun decode(path: String): ScriptFile {
        val size = count(40)
        if (size > 0) require(readUTF() == path)
        val declarations = items(size) { declaration(path) }
        val imports = items(count(11)) { ScriptImport(name(), name(), name(), readBoolean(), offset()) }
        val uses =
            items(count(21)) {
                ScriptUse(
                    name(),
                    position(),
                    readInt(),
                    requireNotNull(UsageKind.entries.getOrNull(readUnsignedByte())),
                    optional(),
                    readInt(),
                    requireNotNull(ReceiverForm.entries.getOrNull(readUnsignedByte())),
                )
            }
        val results = mapping<Int, String>(6) { put(readInt(), name()) }
        val aliases =
            mapping<Int, Int>(8) {
                val offset = readInt()
                val index = readInt()
                require(offset >= 0 && index in uses.indices)
                put(offset, index)
            }
        require(available() == 0)
        return ScriptFile(declarations, imports, uses, results, aliases)
    }

    fun decodeSymbols(
        path: String,
        language: String,
    ): List<IndexedSymbol> {
        val size = count(25)
        if (size > 0) require(readUTF() == path)
        val symbols =
            items(size) {
                symbol(path).also {
                    require(it.languageId == language && it.nameLength == it.name.length)
                    require(it.offset >= 0 && it.line >= 0 && it.column >= 0)
                }
            }
        require(available() == 0)
        return symbols
    }

    private fun symbol(path: String) =
        IndexedSymbol(
            name = name(),
            qualifiedName = name(),
            kind = requireNotNull(NavigationSymbolKind.entries.getOrNull(readUnsignedByte())),
            filePath = path,
            offset = readInt(),
            nameLength = readInt(),
            line = readInt(),
            column = readInt(),
            containerName = optional(),
            signature = optional(),
            languageId = name(),
        )

    private fun declaration(path: String): ScriptDeclaration {
        val symbol = symbol(path)
        val owner = readInt()
        require(owner >= -1 && owner < symbol.offset)
        val bases = items(count(2)) { name() }
        val parameters = mapping<String, ScriptParameter>(14) { put(name(), ScriptParameter(readInt(), position())) }
        return ScriptDeclaration(
            symbol,
            owner,
            bases,
            parameters,
            readBoolean(),
            readBoolean(),
            readBoolean(),
            mapping<String, String>(4) { put(name(), name()) },
            readBoolean(),
            symbol.languageId == "python" && symbol.kind == NavigationSymbolKind.CLASS && readBoolean(),
        )
    }
}
