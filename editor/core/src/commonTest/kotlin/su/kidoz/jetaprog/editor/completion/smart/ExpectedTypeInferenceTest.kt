package su.kidoz.jetaprog.editor.completion.smart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExpectedTypeInferenceTest {
    private fun inferAtEnd(code: String): ExpectedTypeContext = ExpectedTypeInference.inferAt(code, code.length)

    @Test
    fun infersACPlainDeclaration() {
        val context = inferAtEnd("int main() {\n    int total = ")

        assertEquals("int", context.expectedType?.name)
        assertEquals(TypeContextKind.Assignment, context.contextKind)
    }

    @Test
    fun infersAQualifiedCppType() {
        val context = inferAtEnd("void f() {\n    std::string name = ")

        assertEquals("std::string", context.expectedType?.name)
    }

    @Test
    fun infersAGenericCppType() {
        val context = inferAtEnd("void f() {\n    std::vector<int> values = ")

        assertEquals("std::vector", context.expectedType?.name)
        assertEquals(listOf("int"), context.expectedType?.typeParameters?.map { it.name })
    }

    @Test
    fun infersThroughConstAndPointers() {
        assertEquals("char", inferAtEnd("void f() {\n    const char *s = ").expectedType?.name)
        assertEquals("Widget", inferAtEnd("void f() {\n    Widget& w = ").expectedType?.name)
    }

    @Test
    fun infersAKotlinDeclaration() {
        val context = inferAtEnd("fun f() {\n    val count: Int = ")

        assertEquals("Int", context.expectedType?.name)
        assertEquals("kotlin.Int", context.expectedType?.qualifiedName)
    }

    @Test
    fun infersANullableKotlinDeclaration() {
        val context = inferAtEnd("fun f() {\n    var name: String? = ")

        assertEquals("String", context.expectedType?.name)
        assertEquals(true, context.expectedType?.isNullable)
    }

    @Test
    fun infersDeclarationWithPartialPrefixAndReceiverChain() {
        assertEquals("Int", inferAtEnd("fun f() {\n    val count: Int = to").expectedType?.name)
        assertEquals("Int", inferAtEnd("fun f() {\n    val size: Int = \"hello\".le").expectedType?.name)
        assertEquals("Int", inferAtEnd("fun f() {\n    val size: Int = user.profile.age").expectedType?.name)
    }

    @Test
    fun doesNotMistakeCallArgumentInsideTypedDeclarationForAssignmentRhs() {
        val code = "fun f() {\n    val size: Int = parseLength("

        assertNull(inferAtEnd(code).expectedType)
        assertTrue(ExpectedTypeInference.isInCallArguments(code, code.length))
    }

    @Test
    fun infersMultiLanguageTypedDeclarations() {
        assertEquals("number", inferAtEnd("function f() {\n    let count: number = ").expectedType?.name)
        assertEquals("usize", inferAtEnd("fn f() {\n    let mut count: usize = ").expectedType?.name)
        assertEquals("string", inferAtEnd("func f() {\n\tvar name string = ").expectedType?.name)
        assertEquals("int", inferAtEnd("def f():\n    count: int = ").expectedType?.name)
    }

    @Test
    fun infersBooleanForConditionsButNotAfterComparisons() {
        val ifContext = inferAtEnd("fun f() {\n    if (")
        assertEquals("Boolean", ifContext.expectedType?.name)
        assertEquals(TypeContextKind.Condition, ifContext.contextKind)

        val logicalContext = inferAtEnd("fun f() {\n    while (ready && !is")
        assertEquals("Boolean", logicalContext.expectedType?.name)
        assertEquals(TypeContextKind.Condition, logicalContext.contextKind)

        val comparisonContext = inferAtEnd("fun f() {\n    if (count == ")
        assertNull(comparisonContext.expectedType)
    }

    @Test
    fun infersEnclosingReturnTypeAcrossLanguages() {
        val kotlinCode = "fun compute(a: Int): String {\n    if (a > 0) {\n        return "
        val kotlinContext = inferAtEnd(kotlinCode)
        assertEquals("String", kotlinContext.expectedType?.name)
        assertEquals(TypeContextKind.Return, kotlinContext.contextKind)

        val javaCode = "public List<String> names() {\n    else if (flag) {\n        return "
        val javaContext = inferAtEnd(javaCode)
        assertEquals("List", javaContext.expectedType?.name)
        assertEquals(listOf("String"), javaContext.expectedType?.typeParameters?.map { it.name })

        val rustCode = "fn count() -> usize {\n    return "
        assertEquals("usize", inferAtEnd(rustCode).expectedType?.name)

        val pythonCode = "def format_name(x: int) -> str:\n    return "
        assertEquals("str", inferAtEnd(pythonCode).expectedType?.name)

        val voidKotlinCode = "fun run() {\n    return "
        assertNull(inferAtEnd(voidKotlinCode).expectedType)
    }

    @Test
    fun infersThrowableForThrowStatements() {
        val context = inferAtEnd("fun f() {\n    throw ")

        assertEquals("Throwable", context.expectedType?.name)
        assertEquals(TypeContextKind.Throw, context.contextKind)
    }

    @Test
    fun reportsAssignmentWithoutATypeWhenTheVariableAlreadyExists() {
        val code = "void f() {\n    total = "
        val context = inferAtEnd(code)

        assertNull(context.expectedType)
        assertEquals(TypeContextKind.Assignment, context.contextKind)

        val target = ExpectedTypeInference.findAssignmentTarget(code, code.length)
        assertNotNull(target)
        assertEquals(code.indexOf("total"), target.offset)
        assertEquals("total", target.name)
    }

    @Test
    fun findsMemberTargetInQualifiedBareAssignment() {
        val code = "fun f() {\n    this.total = co"
        val target = ExpectedTypeInference.findAssignmentTarget(code, code.length)

        assertNotNull(target)
        assertEquals(code.indexOf("total"), target.offset)
        assertEquals("total", target.name)

        // An indexed assignment expects the element type, which hovering `items` would not give.
        val indexedCode = "fun f() {\n    items[0] = "
        assertNull(ExpectedTypeInference.findAssignmentTarget(indexedCode, indexedCode.length))
    }

    @Test
    fun detectsCallArgumentPositionsAccurately() {
        assertTrue(ExpectedTypeInference.isInCallArguments("compute(", "compute(".length))
        assertTrue(ExpectedTypeInference.isInCallArguments("compute(a, b", "compute(a, b".length))
        assertTrue(ExpectedTypeInference.isInCallArguments("compute(\n    a,\n    b", "compute(\n    a,\n    b".length))
        assertTrue(ExpectedTypeInference.isInCallArguments("parse<Int>(x", "parse<Int>(x".length))
        assertFalse(ExpectedTypeInference.isInCallArguments("compute(a)", "compute(a)".length))
        assertFalse(ExpectedTypeInference.isInCallArguments("if (ready", "if (ready".length))
        assertFalse(ExpectedTypeInference.isInCallArguments("while (cond", "while (cond".length))
    }

    @Test
    fun buildsContextFromSignatureHelpIncludingOverloads() {
        val context =
            ExpectedTypeInference.fromSignatureHelp(
                activeParameterLabel = "count: Int = 0",
                alternativeParameterLabels = listOf("count: Long", "count: Int"),
                parameterIndex = 1,
            )

        assertEquals("Int", context.expectedType?.name)
        assertEquals(TypeContextKind.Argument, context.contextKind)
        assertEquals("count", context.parameterName)
        assertEquals(1, context.parameterIndex)
        assertEquals(listOf("Long"), context.alternativeTypes.map { it.name })
    }

    @Test
    fun buildsContextFromHoverMarkdown() {
        val context = ExpectedTypeInference.fromHover("```kotlin\nval total: Int\n```", "total")

        assertEquals("Int", context.expectedType?.name)
        assertEquals(TypeContextKind.Assignment, context.contextKind)

        val unnamed = ExpectedTypeInference.fromHover("```kotlin\nval total: Int\n```", "name")
        assertEquals(ExpectedTypeContext.None, unnamed)
    }

    @Test
    fun buildsContextFromTheTargetDeclarationLine() {
        val context = ExpectedTypeInference.fromDeclarationLine("    var total: Int = 0", "total")

        assertEquals("Int", context.expectedType?.name)
        assertEquals(TypeContextKind.Assignment, context.contextKind)

        // A declaration without a written type narrows nothing
        assertEquals(ExpectedTypeContext.None, ExpectedTypeInference.fromDeclarationLine("val count = 1", "count"))
    }

    @Test
    fun autoCarriesNoTypeInformation() {
        val context = inferAtEnd("void f() {\n    auto value = ")

        assertNull(context.expectedType, "auto tells us nothing, so nothing should be inferred")
    }

    @Test
    fun givesUpOnAFunctionArgument() {
        // The parameter type needs the language server; guessing would filter wrongly.
        val context = inferAtEnd("void f() {\n    compute(")

        assertNull(context.expectedType)
        assertEquals(TypeContextKind.Unknown, context.contextKind)
    }

    @Test
    fun doesNotReachBackToAnEarlierStatement() {
        // The declaration on the previous line must not be matched against this caret.
        val context = inferAtEnd("void f() {\n    int total = 0;\n    compute(")

        assertNull(context.expectedType)
    }

    @Test
    fun doesNotReachAcrossALineBreak() {
        val context = inferAtEnd("void f() {\n    int total =\n        ")

        assertNull(context.expectedType)
    }

    @Test
    fun emptyInputIsSafe() {
        assertEquals(ExpectedTypeContext.None, ExpectedTypeInference.inferAt("", 0))
        assertEquals(ExpectedTypeContext.None, ExpectedTypeInference.inferAt("int x = 1;", 0))
    }

    @Test
    fun offsetOutOfRangeIsClamped() {
        val code = "int total = "
        assertEquals("int", ExpectedTypeInference.inferAt(code, 9999).expectedType?.name)
    }
}
