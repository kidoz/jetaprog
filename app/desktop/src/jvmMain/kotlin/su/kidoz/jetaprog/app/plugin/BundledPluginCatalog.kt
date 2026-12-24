package su.kidoz.jetaprog.app.plugin

import su.kidoz.jetaprog.plugins.cfamily.CPlugin
import su.kidoz.jetaprog.plugins.cfamily.CppPlugin
import su.kidoz.jetaprog.plugins.cmake.CMakePlugin
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.plugins.dotnet.ef.EntityFrameworkPlugin
import su.kidoz.jetaprog.plugins.dotnet.prolog.DotPrologPlugin
import su.kidoz.jetaprog.plugins.go.GoPlugin
import su.kidoz.jetaprog.plugins.infrastructure.TerraformPlugin
import su.kidoz.jetaprog.plugins.java.JavaPlugin
import su.kidoz.jetaprog.plugins.java.spring.SpringPlugin
import su.kidoz.jetaprog.plugins.javascript.JavaScriptTypeScriptPlugin
import su.kidoz.jetaprog.plugins.just.JustPlugin
import su.kidoz.jetaprog.plugins.kotlin.KotlinPlugin
import su.kidoz.jetaprog.plugins.kotlin.mpp.KotlinMultiplatformPlugin
import su.kidoz.jetaprog.plugins.meson.MesonPlugin
import su.kidoz.jetaprog.plugins.python.PythonPlugin
import su.kidoz.jetaprog.plugins.rust.RustPlugin
import su.kidoz.jetaprog.plugins.vala.ValaPlugin

/**
 * Display metadata for a bundled plugin or feature family.
 */
public data class BundledPluginInfo(
    val id: String,
    val name: String,
    val description: String,
    val version: String,
)

/**
 * The bundled plugins shipped with the IDE, in registration order.
 *
 * `ProjectSession` registers factories for the same set; the
 * settings Plugins panel and the Welcome Hub's Plugins page render this catalog.
 * The ids here match the plugins' manifest ids, so the `disabledPlugins`
 * setting (keyed by manifest id) applies to both the UI and activation gating.
 */
public object BundledPluginCatalog {
    /** Settings rows. Python project metadata shares the Python language switch. */
    public val plugins: List<BundledPluginInfo> =
        listOf(
            KotlinPlugin.descriptor(),
            KotlinMultiplatformPlugin.descriptor(),
            CPlugin.descriptor(),
            CppPlugin.descriptor(),
            DotNetPlugin.descriptor(),
            EntityFrameworkPlugin.descriptor(),
            DotPrologPlugin.descriptor(),
            GoPlugin.descriptor(),
            TerraformPlugin.descriptor(),
            JavaPlugin.descriptor(),
            SpringPlugin.descriptor(),
            JavaScriptTypeScriptPlugin.descriptor(),
            PythonPlugin.descriptor(),
            RustPlugin.descriptor(),
            ValaPlugin.descriptor(),
            MesonPlugin.descriptor(),
            CMakePlugin.descriptor(),
            JustPlugin.descriptor(),
        ).map { BundledPluginInfo(it.id, it.name, it.description, it.version) }
}
