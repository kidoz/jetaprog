package su.kidoz.jetaprog.editor.language

import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.editing.CommentSyntax
import su.kidoz.jetaprog.editor.navigation.index.PrologSymbolExtractor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlLanguageTest {
    @Test
    fun interpreterWinsOverConflictingStatements() {
        for (command in listOf("/usr/bin/perl -w", "/usr/bin/env perl", "/usr/bin/env -S perl -w", "perl5.38")) {
            assertEquals(
                LanguageId.PERL,
                LanguageDefinitionRegistry.detect("run.PL", "\uFEFF#!$command\r\n:- module(x, [])."),
            )
        }
        assertEquals(LanguageId.DOTPROLOG, LanguageDefinitionRegistry.detect("run.pl", "#!/usr/bin/swipl\nuse strict;"))
        assertEquals(LanguageId.DOTPROLOG, LanguageDefinitionRegistry.detect("run.pl", "#!/bin/perlhelper"))
    }

    @Test
    fun recognizesPerlStatementsWithoutShebang() {
        for (line in listOf(
            "use strict;",
            "use warnings;",
            "my \$n = 2;",
            "print 'hello';",
            "sub run {",
            "package Foo::Bar;",
        )) {
            assertEquals(LanguageId.PERL, LanguageDefinitionRegistry.detect("dir/run.pl", "# heading\r\n  $line"), line)
        }
        assertEquals("#", CommentSyntax.lineCommentPrefix(LanguageId.PERL))
        assertTrue(PrologSymbolExtractor().extractSymbols("use strict;\nfoo(bar).", "test.pl").isEmpty())
    }

    @Test
    fun retainsPrologClausesCommentsAndFallback() {
        for (text in listOf(
            ":- module(family, []).\nuse strict;",
            "parent(X, Y) :- child(Y, X).\nuse warnings;",
            "% use strict;\n/*\nuse warnings;\n*/\nparent(a,b).",
            "print('use strict;').",
            "",
            "x".repeat(9000) + "\nuse strict;",
        )) {
            assertEquals(LanguageId.DOTPROLOG, LanguageDefinitionRegistry.detect("family.pl", text))
        }
        assertEquals(LanguageId.DOTPROLOG, LanguageDefinitionRegistry.detectByExtension(".PL"))
        assertEquals(LanguageId.DOTPROLOG, LanguageDefinitionRegistry.detect("facts.PRO", "use strict;"))
        assertEquals(LanguageId.PERL, LanguageDefinitionRegistry.detect("Foo.PM", ":- module(x, [])."))
        assertEquals(LanguageId.PYTHON, LanguageDefinitionRegistry.detect("a.py", "#!/usr/bin/perl"))
        assertEquals("perl", LanguageDefinitionRegistry.lexerIdFor(LanguageId.PERL))
    }
}
