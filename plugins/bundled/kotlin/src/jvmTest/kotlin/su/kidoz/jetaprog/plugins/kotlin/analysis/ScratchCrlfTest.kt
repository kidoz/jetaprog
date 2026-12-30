package su.kidoz.jetaprog.plugins.kotlin.analysis

import java.io.File
import kotlin.test.Test

class ScratchCrlfTest {
    private val stdlibPath: String =
        File(
            Unit::class.java.protectionDomain.codeSource.location
                .toURI(),
        ).absolutePath

    @Test
    fun scratchReverseCache() {
        val raw = "package demo\r\n\r\nfun test() {\r\n    println(missing)\r\n}\r\n"
        val lf = raw.replace("\r\n", "\n")
        val session = KotlinAnalysisSession(listOf(stdlibPath), emptyList())
        session.use {
            val first = session.editorFile(lf)
            val second = session.editorFile(raw)
            println("REVERSE first=${first.textLength} second=${second.textLength} same=${first === second}")
        }
    }
}
