package su.kidoz.jetaprog.dap.service

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class DotNetHandshakeTest {
    @Test
    fun earlyInitializedWaitsForLaunchButDoesNotRequireLaunchResponse() =
        runBlocking {
            val adapter = EarlyAdapter()
            val process = mockk<RunningProcess>(relaxed = true)
            every { process.inputStream } returns adapter.input
            every { process.outputStream } returns adapter
            val executor = mockk<ProcessExecutor>()
            coEvery { executor.start(any()) } returns Result.success(process)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val service = DebugService(executor, scope)
            val target =
                RunConfiguration(
                    ConfigurationId.generate(),
                    ".NET",
                    ConfigurationType.DOTNET_DEBUG,
                    settings = ConfigurationSettings.DotNetDebug(programPath = "App.dll"),
                )
            try {
                withTimeout(5000) { service.startDebugSession(target, ".").getOrThrow() }
                assertEquals(listOf("initialize", "launch", "configurationDone"), adapter.commands)
            } finally {
                service.dispose()
                scope.cancel()
                adapter.close()
            }
        }

    private class EarlyAdapter : ByteArrayOutputStream() {
        val input = PipedInputStream()
        val commands = mutableListOf<String>()
        private val replies = PipedOutputStream(input)

        override fun flush() {
            val body = toString(Charsets.UTF_8).substringAfter("\r\n\r\n")
            reset()
            val command =
                Json
                    .parseToJsonElement(body)
                    .jsonObject
                    .getValue("command")
                    .jsonPrimitive.content
            commands.add(command)
            when (command) {
                "initialize" -> {
                    emit("""{"seq":1,"type":"event","event":"initialized"}""")
                    respond(1, command)
                }

                "configurationDone" -> {
                    respond(3, command)
                    respond(2, "launch")
                }
            }
        }

        private fun respond(
            request: Int,
            command: String,
        ) {
            emit(
                """{"seq":${request + 1},"type":"response","request_seq":$request,"command":"$command","success":true,"body":{}}""",
            )
        }

        private fun emit(body: String) {
            replies.write("Content-Length: ${body.length}\r\n\r\n$body".toByteArray())
            replies.flush()
        }

        override fun close() {
            replies.close()
            super.close()
        }
    }
}
