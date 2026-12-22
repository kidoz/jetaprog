package su.kidoz.jetaprog.build.server

import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.platform.process.ProcessConfig
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime

internal fun localCommand(
    settings: TomcatLocalSettings,
    base: File,
    deployments: Map<String, File>,
    debug: Boolean,
): ProcessConfig {
    val home = File(settings.tomcatHome).canonicalFile
    val bootstrap = home.resolve("bin/bootstrap.jar")
    val juli = home.resolve("bin/tomcat-juli.jar")
    require(bootstrap.isFile && juli.isFile) { "Tomcat Home must contain bin/bootstrap.jar and bin/tomcat-juli.jar." }
    val javaHome = File(settings.javaHome.ifBlank { System.getProperty("java.home") })
    val java = javaHome.resolve("bin/java.exe").takeIf { it.isFile } ?: javaHome.resolve("bin/java")
    require(java.isFile) { "Java executable missing in $javaHome." }
    for (port in listOfNotNull(settings.httpPort, settings.debugPort.takeIf { debug })) {
        ServerSocket().use { socket ->
            runCatching { socket.bind(InetSocketAddress("127.0.0.1", port)) }
                .getOrElse { error("Port $port is unavailable on 127.0.0.1.") }
        }
    }
    listOf("logs", "temp", "webapps", "work", "conf/Catalina/localhost").forEach { base.resolve(it).mkdirs() }
    val conf = base.resolve("conf")
    for (name in listOf("web.xml", "context.xml", "catalina.properties", "logging.properties")) {
        home.resolve("conf/$name").takeIf { it.isFile }?.copyTo(conf.resolve(name))
    }
    conf.resolve("server.xml").writeText(
        """
        <Server port="-1">
          <Service name="Catalina">
            <Connector address="127.0.0.1" port="${settings.httpPort}" protocol="HTTP/1.1" bindOnInit="false" />
            <Engine name="Catalina" defaultHost="localhost">
              <Host name="localhost" appBase="webapps" autoDeploy="true" unpackWARs="false"/>
            </Engine>
          </Service>
        </Server>
        """.trimIndent(),
    )
    writeContexts(base, deployments, settings.preserveSessionsOnRedeploy)
    val command =
        buildList {
            add(java.absolutePath)
            addAll(vmArguments(settings.jvmOptions))
            if (debug) {
                add(
                    "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:${settings.debugPort}",
                )
            }
            add("-Dcatalina.home=$home")
            add("-Dcatalina.base=$base")
            add("-Djava.io.tmpdir=$base/temp")
            add("-Djava.util.logging.config.file=$conf/logging.properties")
            add("-Djava.util.logging.manager=org.apache.juli.ClassLoaderLogManager")
            add("-classpath")
            add("$bootstrap${File.pathSeparator}$juli")
            add("org.apache.catalina.startup.Bootstrap")
            add("start")
        }
    return ProcessConfig(
        command,
        base.path,
        settings.environment +
            mapOf("CATALINA_HOME" to home.path, "CATALINA_BASE" to base.path, "JAVA_HOME" to javaHome.path),
        redirectErrorStream = true,
        killDescendants = true,
    )
}

internal fun vmArguments(text: String): List<String> =
    buildList {
        val token = StringBuilder()
        var quoted = false
        for (character in text) {
            when {
                character == '"' -> {
                    quoted = !quoted
                }

                character.isWhitespace() && !quoted -> {
                    if (token.isNotEmpty()) {
                        add(token.toString())
                        token.clear()
                    }
                }

                else -> {
                    token.append(character)
                }
            }
        }
        require(!quoted) { "Unclosed quote in JVM options." }
        if (token.isNotEmpty()) add(token.toString())
    }

internal fun writeContexts(
    base: File,
    deployments: Map<String, File>,
    preserve: Boolean,
) {
    for ((context, file) in deployments) {
        val name = context.drop(1).replace('/', '#').ifEmpty { "ROOT" }
        val target = base.resolve("conf/Catalina/localhost/$name.xml")
        val path =
            file.path
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace("\"", "&quot;")
        val manager = if (preserve) "<Manager pathname=\"SESSIONS.ser\"/>" else "<Manager pathname=\"\"/>"
        val draft = Files.createTempFile(target.parentFile.toPath(), "context", ".tmp")
        Files.writeString(draft, "<Context docBase=\"$path\">$manager</Context>")
        if (target.exists()) {
            Files.setLastModifiedTime(
                draft,
                FileTime.fromMillis(
                    maxOf(
                        System.currentTimeMillis(),
                        target.lastModified() + 1,
                    ),
                ),
            )
        }
        Files.move(draft, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
