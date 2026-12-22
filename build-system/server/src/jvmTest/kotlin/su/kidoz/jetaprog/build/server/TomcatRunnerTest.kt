package su.kidoz.jetaprog.build.server

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import su.kidoz.jetaprog.configuration.DeploymentSource
import su.kidoz.jetaprog.configuration.TomcatDeployment
import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.configuration.TomcatRemoteSettings
import su.kidoz.jetaprog.configuration.tomcatProblem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TomcatRunnerTest {
    @TempDir
    lateinit var root: File

    @Test
    fun rejectsUnsafeAndConflictingDeployments() {
        val settings = TomcatLocalSettings("home", DeploymentSource.WarFile("app.war"))
        assertNotNull(settings.copy(contextPath = "/../conf").tomcatProblem())
        assertNotNull(
            settings
                .copy(
                    additionalDeployments = listOf(TomcatDeployment("/", settings.deploymentSource)),
                ).tomcatProblem(),
        )
        assertNotNull(settings.copy(httpPort = 0).tomcatProblem())
        assertEquals(listOf("-Dkey=a b", "-Xmx1g"), vmArguments("-Dkey=\"a b\" -Xmx1g"))
        val war = root.resolve("target/a.war")
        war.parentFile.mkdirs()
        war.createNewFile()
        assertEquals(war.canonicalFile, resolveArtifact(root, DeploymentSource.MavenArtifact()))
        root.resolve("target/b.war").createNewFile()
        assertFailsWith<IllegalStateException> { resolveArtifact(root, DeploymentSource.MavenArtifact()) }
    }

    @Test
    fun projectWrappersBuildBothArtifactsAndFailuresBlockDeployment() {
        val windows = System.getProperty("os.name").startsWith("Windows")

        fun wrapper(
            name: String,
            extension: String,
            destination: String,
            expected: String,
        ) {
            val script = root.resolve(if (windows) name + extension else name)
            val lines =
                if (windows) {
                    listOf(
                        "@echo off",
                        "if not \"%1\"==\"$expected\" exit /b 9",
                        "copy /Y input.war ${File(destination).path}",
                    )
                } else {
                    listOf("#!/bin/sh", "test \"$1\" = \"$expected\" || exit 9", "cp input.war $destination")
                }
            script.writeText(lines.joinToString(if (windows) "\r\n" else "\n", postfix = "\n"))
            if (!windows) assertTrue(script.setExecutable(true))
        }
        root.resolve("input.war").writeText("fixture")
        root.resolve("build/libs").mkdirs()
        root.resolve("target").mkdirs()
        wrapper("gradlew", ".bat", "build/libs/app.war", "war")
        wrapper("mvnw", ".cmd", "target/app.war", "package")
        val settings =
            TomcatLocalSettings(
                root.path,
                DeploymentSource.GradleArtifact("war"),
                additionalDeployments = listOf(TomcatDeployment("/maven", DeploymentSource.MavenArtifact())),
            )
        val runner = TomcatRunner(JvmProcessExecutor(), root) {}
        runBlocking {
            val error = assertFailsWith<IllegalArgumentException> { runner.run(settings) }
            assertTrue("bootstrap.jar" in error.message.orEmpty())
            assertEquals("fixture", root.resolve("build/libs/app.war").readText())
            assertEquals("fixture", root.resolve("target/app.war").readText())
            val failure =
                assertFailsWith<IllegalStateException> {
                    runner.run(settings.copy(deploymentSource = DeploymentSource.GradleArtifact("bad")))
                }
            assertTrue("exited with 9" in failure.message.orEmpty())
        }
    }

    @Test
    fun managerUploadsWarAndChecksTextStatus() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var response = "OK - deployed"
        val uploads = mutableListOf<String>()
        server.createContext("/manager/text/deploy") { exchange ->
            val body = exchange.requestBody.readAllBytes().decodeToString()
            uploads.add(
                "${exchange.requestMethod} ${exchange.requestURI.query} $body ${exchange.requestHeaders.getFirst(
                    "Authorization",
                )}",
            )
            val bytes = response.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val settings =
                TomcatRemoteSettings(
                    "127.0.0.1",
                    server.address.port,
                    username = "api",
                    password = "test",
                    deploymentSource = DeploymentSource.WarFile("app.war"),
                    contextPath = "/demo",
                )
            root.resolve("app.war").writeText("war")
            val runner = TomcatRunner(JvmProcessExecutor(), root) {}
            assertNotNull(settings.copy(host = "example.org").tomcatProblem())
            runBlocking {
                assertEquals(0, runner.run(settings))
                assertEquals("PUT path=/demo&update=true war Basic YXBpOnRlc3Q=", uploads.single())
                response = "FAIL - rejected"
                assertFailsWith<IllegalStateException> { runner.run(settings) }
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun liveManagerDeploysIntoAnIndependentLoopbackServer() {
        val home = System.getenv("JETAPROG_TEST_TOMCAT")
        assumeTrue(!home.isNullOrBlank() && File(home, "webapps/manager").isDirectory)
        val port = ServerSocket(0).use { it.localPort }
        val server = root.resolve("instance")
        val war = DeploymentSource.WarFile("test.war")
        val local = TomcatLocalSettings(home, war, httpPort = port)
        val launch = localCommand(local, server, emptyMap(), false)
        File(home, "webapps/manager").copyRecursively(server.resolve("webapps/manager"))
        val secret = UUID.randomUUID().toString()
        server.resolve("conf/tomcat-users.xml").writeText(
            """<tomcat-users><user username="test" password="$secret" roles="manager-script"/></tomcat-users>""",
        )
        val config = server.resolve("conf/server.xml")
        config.writeText(
            config.readText().replace(
                "<Host ",
                """<Realm className="org.apache.catalina.realm.MemoryRealm"/><Host """,
            ),
        )
        ZipOutputStream(root.resolve("test.war").outputStream()).use {
            it.putNextEntry(ZipEntry("index.html"))
            it.write("uploaded".toByteArray())
        }
        val settings =
            TomcatRemoteSettings(
                "127.0.0.1",
                port,
                username = "test",
                password = secret,
                deploymentSource = war,
                contextPath = "/test",
            )
        val executor = JvmProcessExecutor()
        runBlocking {
            val process = executor.start(launch).getOrThrow()
            try {
                withTimeout(30000) {
                    while (runCatching { java.net.Socket("127.0.0.1", port).close() }.isFailure) {
                        check(process.isAlive)
                        delay(200)
                    }
                }
                val runner = TomcatRunner(executor, root, ::println)
                assertEquals(0, runner.run(settings))
                assertEquals("uploaded", URI("http://127.0.0.1:$port/test/index.html").toURL().readText())
            } finally {
                process.kill()
                assertTrue(process.waitFor() != 0 || !process.isAlive)
            }
        }
    }

    @Test
    fun realTomcatServesBothFormatsRedeploysAndStops() {
        val home = System.getenv("JETAPROG_TEST_TOMCAT")
        assumeTrue(!home.isNullOrBlank(), "Set JETAPROG_TEST_TOMCAT to an unpacked Tomcat installation")
        val port = ServerSocket(0).use { it.localPort }
        val app = root.resolve("web & app").apply { mkdirs() }
        app.resolve("index.html").writeText("first")

        fun archive(value: String) {
            ZipOutputStream(root.resolve("sample.war").outputStream()).use {
                it.putNextEntry(ZipEntry("index.html"))
                it.write(value.toByteArray())
            }
        }
        archive("packed")
        val settings =
            TomcatLocalSettings(
                home,
                DeploymentSource.ExplodedWar(app.path),
                httpPort = port,
                additionalDeployments = listOf(TomcatDeployment("/sample", DeploymentSource.WarFile("sample.war"))),
            )
        val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
        val runner =
            TomcatRunner(JvmProcessExecutor(), root) { line ->
                if (line.startsWith("Tomcat listening")) ready.complete(Unit)
                println(line)
            }
        runBlocking {
            val job = launch { runner.run(settings) }

            suspend fun awaitPage(
                path: String,
                expected: String?,
            ) {
                withTimeout(45000) {
                    val url = URI("http://127.0.0.1:$port/$path").toURL()
                    while (true) {
                        val page =
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    url
                                        .openConnection()
                                        .apply {
                                            readTimeout = 1500
                                            connectTimeout = 1000
                                        }.getInputStream()
                                        .bufferedReader()
                                        .use { it.readText() }
                                }.getOrNull()
                            }
                        if (page == expected) break
                        delay(250)
                    }
                }
            }
            try {
                awaitPage("index.html", "first")
                awaitPage("sample/index.html", "packed")
                withTimeout(5000) { ready.await() }
                archive("updated")
                runner.redeploy(settings)
                awaitPage("sample/index.html", "updated")
                assertTrue(job.isActive)
            } finally {
                job.cancelAndJoin()
            }
            awaitPage("index.html", null)
        }
    }
}
