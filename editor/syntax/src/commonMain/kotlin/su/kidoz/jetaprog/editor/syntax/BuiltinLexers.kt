package su.kidoz.jetaprog.editor.syntax

import su.kidoz.jetaprog.editor.syntax.c.CLexer
import su.kidoz.jetaprog.editor.syntax.cmake.CMakeLexer
import su.kidoz.jetaprog.editor.syntax.config.HclLexer
import su.kidoz.jetaprog.editor.syntax.config.YamlLexer
import su.kidoz.jetaprog.editor.syntax.cpp.CppLexer
import su.kidoz.jetaprog.editor.syntax.csharp.CSharpLexer
import su.kidoz.jetaprog.editor.syntax.dockerfile.DockerfileLexer
import su.kidoz.jetaprog.editor.syntax.gitignore.GitignoreLexer
import su.kidoz.jetaprog.editor.syntax.go.GoLexer
import su.kidoz.jetaprog.editor.syntax.gomod.GoModLexer
import su.kidoz.jetaprog.editor.syntax.groovy.GroovyLexer
import su.kidoz.jetaprog.editor.syntax.java.JavaLexer
import su.kidoz.jetaprog.editor.syntax.javascript.JavaScriptLexer
import su.kidoz.jetaprog.editor.syntax.javascript.TypeScriptLexer
import su.kidoz.jetaprog.editor.syntax.json.JsonLexer
import su.kidoz.jetaprog.editor.syntax.just.JustLexer
import su.kidoz.jetaprog.editor.syntax.kotlin.KotlinLexer
import su.kidoz.jetaprog.editor.syntax.makefile.MakefileLexer
import su.kidoz.jetaprog.editor.syntax.markdown.MarkdownLexer
import su.kidoz.jetaprog.editor.syntax.meson.MesonLexer
import su.kidoz.jetaprog.editor.syntax.pkgbuild.PkgbuildLexer
import su.kidoz.jetaprog.editor.syntax.prolog.PrologLexer
import su.kidoz.jetaprog.editor.syntax.python.PythonLexer
import su.kidoz.jetaprog.editor.syntax.rust.RustLexer
import su.kidoz.jetaprog.editor.syntax.sql.SqlDialect
import su.kidoz.jetaprog.editor.syntax.sql.SqlLexer
import su.kidoz.jetaprog.editor.syntax.toml.TomlLexer
import su.kidoz.jetaprog.editor.syntax.vala.ValaLexer
import su.kidoz.jetaprog.editor.syntax.xml.XmlLexer

/**
 * Registers every hand-written lexer bundled with the IDE into [LexerRegistry].
 */
public object BuiltinLexers {
    /** Shared HCL scanner for highlighting and native Terraform analysis. */
    public val hcl: Lexer = HclLexer()

    /**
     * Registers all built-in lexers. Safe to call more than once.
     */
    public fun registerAll() {
        LexerRegistry.register(KotlinLexer())
        LexerRegistry.register(ValaLexer())
        LexerRegistry.register(GoLexer())
        LexerRegistry.register(GoModLexer())
        LexerRegistry.register(GoModLexer(GoModLexer.WORK_LANGUAGE_ID))
        LexerRegistry.register(GoModLexer(GoModLexer.SUM_LANGUAGE_ID))
        LexerRegistry.register(JavaLexer())
        LexerRegistry.register(GroovyLexer())
        LexerRegistry.register(JavaScriptLexer())
        LexerRegistry.register(TypeScriptLexer())
        LexerRegistry.register(JsonLexer())
        LexerRegistry.register(RustLexer())
        LexerRegistry.register(CLexer())
        LexerRegistry.register(CppLexer())
        LexerRegistry.register(CSharpLexer())
        LexerRegistry.register(
            su.kidoz.jetaprog.editor.syntax.razor
                .RazorLexer(),
        )
        LexerRegistry.register(
            su.kidoz.jetaprog.editor.syntax.visualbasic
                .VisualBasicLexer(),
        )
        LexerRegistry.register(
            su.kidoz.jetaprog.editor.syntax.fsharp
                .FSharpLexer(),
        )
        LexerRegistry.register(SqlLexer())
        LexerRegistry.register(SqlLexer(SqlDialect.POSTGRESQL))
        LexerRegistry.register(SqlLexer(SqlDialect.STARROCKS))
        LexerRegistry.register(MesonLexer())
        LexerRegistry.register(CMakeLexer())
        LexerRegistry.register(DockerfileLexer())
        LexerRegistry.register(MakefileLexer())
        LexerRegistry.register(XmlLexer())
        LexerRegistry.register(XmlLexer("msbuild"))
        LexerRegistry.register(SlnLexer())
        LexerRegistry.register(JsonLexer())
        LexerRegistry.register(JsonLexer("slnf"))
        LexerRegistry.register(TomlLexer())
        LexerRegistry.register(YamlLexer())
        LexerRegistry.register(hcl)
        LexerRegistry.register(MarkdownLexer())
        LexerRegistry.register(PythonLexer())
        LexerRegistry.register(GitignoreLexer())
        LexerRegistry.register(PerlLexer())
        LexerRegistry.register(PrologLexer())
        LexerRegistry.register(JustLexer())
        LexerRegistry.register(PkgbuildLexer())
    }
}
