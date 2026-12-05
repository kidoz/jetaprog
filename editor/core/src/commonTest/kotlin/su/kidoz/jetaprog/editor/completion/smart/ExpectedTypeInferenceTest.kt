package su.kidoz.jetaprog.editor.completion.smart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ExpectedTypeInferenceTest {
    private fun inferAtEnd(code: String): ExpectedTypeContext = ExpectedTypeInference.inferAt(code, code.length)

    private fun callSiteAtEnd(code: String): ExpectedTypeInference.CallSite? =
        ExpectedTypeInference.findCallSite(code, code.length)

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
        val callSite = callSiteAtEnd(code)

        assertNull(inferAtEnd(code).expectedType)
        assertNotNull(callSite)
        assertEquals(code.indexOf("parseLength"), callSite.calleeOffset)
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
    fun describesTheCallTheCaretSitsIn() {
        val first = callSiteAtEnd("compute(")
        assertEquals(ExpectedTypeInference.CallSite(calleeOffset = 0, argumentIndex = 0), first)

        assertEquals(1, callSiteAtEnd("compute(a, b")?.argumentIndex)
        assertEquals(1, callSiteAtEnd("compute(\n    a,\n    b")?.argumentIndex)

        assertEquals(0, callSiteAtEnd("parse<Int>(x")?.calleeOffset)
        assertEquals(4, callSiteAtEnd("obj.render(x")?.calleeOffset)

        // The nearest unclosed list wins, and only its own commas separate arguments
        val nested = callSiteAtEnd("outer(inner(a, ")
        assertEquals(6, nested?.calleeOffset)
        assertEquals(1, nested?.argumentIndex)

        assertEquals(1, callSiteAtEnd("run({ x -> x }, ")?.argumentIndex)
        assertEquals(1, callSiteAtEnd("join(mapOf<String, Int>(1 to 2), ")?.argumentIndex)
        assertEquals(1, callSiteAtEnd("join(\"a, b\", ")?.argumentIndex)
    }

    @Test
    fun recognisesAnArgumentPassedByName() {
        val named = callSiteAtEnd("render(title = ")
        assertEquals("title", named?.argumentName)
        assertEquals(0, named?.argumentIndex)

        val secondNamed = callSiteAtEnd("render(\"x\", count = ")
        assertEquals("count", secondNamed?.argumentName)
        assertEquals(1, secondNamed?.argumentIndex)

        // A comparison is not an argument passed by name
        assertNull(callSiteAtEnd("check(a == ")?.argumentName)
    }

    @Test
    fun findsNoCallOutsideAnArgumentList() {
        assertNull(callSiteAtEnd("compute(a)"))
        assertNull(callSiteAtEnd("if (ready"))
        assertNull(callSiteAtEnd("while (cond"))
        assertNull(callSiteAtEnd("list.map { "))
        assertNull(callSiteAtEnd(""))
    }

    @Test
    fun readsAnArgumentTypeOffTheCalleeDeclaration() {
        val content = "fun render(title: String, count: Int) {\n    render(\"x\", "
        val context =
            ExpectedTypeInference.fromCalleeDeclarations(
                content,
                listOf(content.indexOf("render")),
                requireNotNull(callSiteAtEnd(content)),
            )

        assertEquals("Int", context.expectedType?.name)
        assertEquals(TypeContextKind.Argument, context.contextKind)
        assertEquals("count", context.parameterName)
        assertEquals(1, context.parameterIndex)
    }

    @Test
    fun readsANamedArgumentOffTheCalleeDeclaration() {
        val content = "fun render(title: String, count: Int) {\n    render(count = "
        val context =
            ExpectedTypeInference.fromCalleeDeclarations(
                content,
                listOf(content.indexOf("render")),
                requireNotNull(callSiteAtEnd(content)),
            )

        assertEquals("Int", context.expectedType?.name)
        assertEquals(1, context.parameterIndex)
    }

    @Test
    fun readsParameterListsAcrossDeclarationShapes() {
        // Go-to-definition lands on the callee's name within its declaration
        fun expectedType(
            declaration: String,
            call: String,
        ): String? {
            val content = "$declaration\n$call"
            val context =
                ExpectedTypeInference.fromCalleeDeclarations(
                    content,
                    listOf(content.indexOf(call.substringBefore('('))),
                    requireNotNull(callSiteAtEnd(content)),
                )
            return context.expectedType?.name
        }

        // Multi-line, with a trailing comma
        assertEquals("Int", expectedType("fun render(\n    title: String,\n    count: Int,\n) {", "render(\"x\", "))
        // The primary constructor of a class being instantiated
        assertEquals("String", expectedType("class Order(val id: String) {", "Order("))
        // Type parameters and a receiver before the name
        assertEquals("Int", expectedType("fun <T> List<T>.elementAt(index: Int): T = this[index]", "elementAt("))
        // Type parameters after the name, as TypeScript, Java and Rust write them
        assertEquals("List", expectedType("function parse<T>(input: List<T>): T {", "parse("))
        // Types before parameter names
        assertEquals("String", expectedType("public void render(String title) {", "render("))
        // Default values with commas and brackets of their own
        assertEquals(
            "Int",
            expectedType("fun configure(host: String = \"a,b\", port: Int = 8080) {", "configure(\"h\", "),
        )
    }

    @Test
    fun declinesDeclarationsThatTypeNoArgument() {
        fun expectedType(
            declaration: String,
            call: String,
        ): String? {
            val content = "$declaration\n$call"
            val context =
                ExpectedTypeInference.fromCalleeDeclarations(
                    content,
                    listOf(content.indexOf(call.substringBefore('('))),
                    requireNotNull(callSiteAtEnd(content)),
                )
            return context.expectedType?.name
        }

        // A property of a function type is not a declaration with a parameter list
        assertNull(expectedType("val handler: () -> Unit = {}", "handler("))
        // A parameter with no written type
        assertNull(expectedType("fun log(message) {", "log("))
        // More arguments than the declaration has parameters
        assertNull(expectedType("fun render(title: String) {", "render(\"x\", "))
    }

    @Test
    fun treatsAnOverloadedCalleeAsAlternatives() {
        val content = "fun render(title: String) {}\nfun render(count: Int) {}\nval text = render("
        val firstDeclaration = content.indexOf("render")
        val secondDeclaration = content.indexOf("render", firstDeclaration + 1)

        val context =
            ExpectedTypeInference.fromCalleeDeclarations(
                content,
                listOf(firstDeclaration, secondDeclaration),
                requireNotNull(callSiteAtEnd(content)),
            )

        assertEquals("String", context.expectedType?.name)
        assertEquals(listOf("Int"), context.alternativeTypes.map { it.name })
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
