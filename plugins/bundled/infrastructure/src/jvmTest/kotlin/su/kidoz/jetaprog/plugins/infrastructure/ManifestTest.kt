package su.kidoz.jetaprog.plugins.infrastructure

import su.kidoz.jetaprog.common.text.TextPosition
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ManifestTest {
    private val deployment =
        """
        apiVersion: apps/v1
        kind: Deployment
        metadata: {name: demo}
        spec:
          replicas: 2
          selector: {matchLabels: {app: demo}}
          template:
            metadata: {labels: {app: demo}}
            spec:
              containers:
                - name: demo
                  image: nginx:1.27
        """.trimIndent()
    private val service =
        """
        apiVersion: v1
        kind: Service
        metadata: {name: demo}
        spec:
          selector: {app: demo}
          ports:
            - port: 80
              targetPort: http
        """.trimIndent()
    private val crd =
        """
        apiVersion: apiextensions.k8s.io/v1
        kind: CustomResourceDefinition
        metadata: {name: widgets.example.org}
        spec:
          group: example.org
          names: {kind: Widget, plural: widgets}
          scope: Namespaced
          versions:
            - name: v1
              served: true
              storage: true
              schema:
                openAPIV3Schema:
                  type: object
                  properties:
                    spec:
                      type: object
                      properties:
                        mode: {type: string, enum: [fast, slow]}
                        extra: {type: object, x-kubernetes-preserve-unknown-fields: true}
        ---
        apiVersion: example.org/v1
        kind: Widget
        spec:
          extra: {anything: 5}
          mode: fast
        """.trimIndent()

    private fun items(
        marked: String,
        json: Boolean = false,
    ) = marked.substringBefore('|').let { before ->
        val pos = TextPosition(before.count { it == '\n' }, before.substringAfterLast('\n').length)
        manifestItems(marked.replace("|", ""), before.length, pos, json).associate { it.label to it.insertText }
    }

    @Test
    fun mixedStreamUsesEachResourceKind() {
        val mixed = "$deployment\n---\n$service"
        assertEquals(emptyList(), manifestProblems("file.yaml", mixed))
        val bad = mixed.replace("replicas: 2", "replcias: 2\n  replicas: \"two\"")
        val results = manifestProblems("file.yaml", bad)
        assertEquals(2, results.size)
        assertEquals(TextPosition(4, 2), results.first().range.start)
        assertEquals(TextPosition(5, 12), results.last().range.start)
        val fields = items(mixed.replace("ports:", "po|rts:"))
        assertEquals("ports", fields["ports"])
        assertFalse("replicas" in fields)
    }

    @Test
    fun contextualKeysSuppressDuplicatesAndPreserveValues() {
        val fields = items(deployment.replace("image: nginx:1.27", "im|"))
        assertEquals("image: ", fields["image"])
        assertEquals("imagePullPolicy: ", fields["imagePullPolicy"])
        assertFalse("name" in fields)
        assertEquals("image", items(deployment.replace("image:", "im|g:"))["image"])
        assertTrue("Deployment" in items("apiVersion: apps/v1\nkind: D|"))
        assertTrue("apps/v1" in items("kind: Deployment\napiVersion: ap|"))
        assertTrue("true" in items(service + "\n  publishNotReadyAddresses: |"))
    }

    @Test
    fun jsonAndListResources() {
        val json = """{"apiVersion":"v1","kind":"List","items":[{"kind":"Pod","apiVersion":"v1","spec":{"bad":1}}]}"""
        val problems = manifestProblems("file.json", json, true)
        assertTrue(problems.any { "containers" in it.message })
        assertTrue(problems.any { "bad" in it.message })
        assertEquals("\"containers\"", items(json.replace("bad", "co|"), true)["containers"])
    }

    @Test
    fun localCrdUsesServedSchemaAndEnum() {
        assertEquals(emptyList(), manifestProblems("file.yml", crd))
        assertEquals(setOf("fast", "slow"), items(crd.replace("mode: fast", "mode: |")).keys)
        assertEquals(1, manifestProblems("file.yml", crd.replace("mode: fast", "mode: invalid")).size)
        assertTrue(manifestProblems("file.yml", crd.replace("served: true", "served: false")).isEmpty())
        val entries = crd.split("\n---\n").joinToString("\n") { "-\n" + it.prependIndent("  ") }
        val list = "apiVersion: v1\nkind: List\nitems:\n$entries"
        assertEquals(setOf("fast", "slow"), items(list.replace("mode: fast", "mode: |")).keys)
    }

    @Test
    fun enumCompletionPreservesScalarTypes() {
        val marked = crd.replace("mode: fast", "mode: |")
        val strings = items(marked.replace("[fast, slow]", "['true', '5', 'x: y']"))
        assertEquals("\"true\"", strings["true"])
        assertEquals("\"5\"", strings["5"])
        assertEquals("\"x: y\"", strings["x: y"])
        val numbers = items(marked.replace("string, enum: [fast, slow]", "integer, enum: [1, 2]"))
        assertEquals("2", numbers["2"])
    }

    @Test
    fun genericYamlKeepsSyntaxWithoutInventingKubernetesFields() {
        assertTrue(manifestProblems("application.yml", "spring:\n  foo: 1").isEmpty())
        assertTrue(items("spring:\n  pr|").isEmpty())
        assertTrue(manifestProblems("a/templates/service.yaml", "spec: {{ .Values.spec }}").isEmpty())
        assertTrue(manifestProblems("file.yaml", "root: [").isNotEmpty())
        val duplicate = manifestProblems("file.yaml", "{emoji: 😀, key: 1, key: 2}").single()
        assertEquals(TextPosition(0, 20), duplicate.range.start)
        assertTrue(manifestProblems("file.yaml", "[".repeat(5000)).isEmpty())
    }

    @Test
    fun suggestsTypedValuesAndOnlySameNamespaceNames() {
        assertTrue("apps/v1" in items("apiVersion: ap|"))
        assertTrue("ClusterIP" in items(service + "\n  type: Cl|"))
        val secret = "apiVersion: v1\nkind: Secret\nmetadata: {name: test}\nstringData: {x: hidden}\n---\n"
        val other = secret.replace("name: test", "name: ignored, namespace: other")
        val pod = deployment + "\n          envFrom:\n            - secretRef:\n                name: |"
        assertEquals(setOf("test"), items(secret + other + pod).keys)
    }

    @Test
    fun savedSiblingCrdIsScopedToItsDirectory() {
        val root = Files.createTempDirectory("custom resources").toFile()
        try {
            val schema = root.resolve("crds.yaml")
            val uri = root.resolve("widget.yaml").toURI().toString()
            val document = crd.substringAfter("---\n").replace("mode: fast", "mode: invalid")
            schema.writeText(crd.substringBefore("---\n"))
            assertTrue("fast" in manifestProblems(uri, document).single().message)
            val text = document.substringBefore("invalid")
            val position = TextPosition(text.count { it == '\n' }, text.substringAfterLast('\n').length)
            assertEquals(2, manifestItems(text, text.length, position, false, uri).size)
            schema.delete()
            assertTrue(manifestProblems(uri, document).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }
}
