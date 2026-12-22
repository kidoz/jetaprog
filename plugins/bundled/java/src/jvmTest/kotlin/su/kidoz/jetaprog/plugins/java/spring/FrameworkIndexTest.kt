package su.kidoz.jetaprog.plugins.java.spring

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FrameworkIndexTest {
    @Test
    fun candidatesIncludeInterfaceConstructorAndXmlReferences() =
        runBlocking {
            val dir = Files.createTempDirectory("beans").toFile()
            try {
                dir.resolve("App.java").writeText(
                    """
                    // @Component class Ignored {}
                    @Service
                    class RealStore implements Store {}
                    @Controller
                    class Orders {
                        Orders(Store store) {}
                        @GetMapping("/orders")
                        String list() { return ""; }
                    }
                    @Configuration
                    class Config {
                        @Autowired private Store field;
                        @Inject @Qualifier("primary") Store named;
                        @Bean
                        public Clock clock() { return null; }
                    }
                    """.trimIndent(),
                )
                dir.resolve("Module.kt").writeText("@Singleton class KService(val clock: Clock)")
                dir.resolve("spring.xml").writeText(
                    """<beans><bean id="backup" class="demo.Store"/><property name="db" ref="backup"/></beans>""",
                )
                val sites = FrameworkIndex.scan(dir, listOf(dir))
                assertTrue(sites.none { it.name == "ignored" })
                assertTrue(sites.any { it.name == "/orders" && it.line == 6 })
                val stores = sites.filter { it.reference == "Store" }
                assertEquals(2, stores.size)
                assertTrue(sites.any { it.reference == "primary" })
                val store = stores.first()
                assertEquals(setOf("realStore", "backup"), store.candidates(sites).map { it.name }.toSet())
                assertEquals(
                    "backup",
                    sites
                        .single { it.reference == "backup" }
                        .candidates(sites)
                        .single()
                        .name,
                )
                assertEquals(
                    "clock",
                    sites
                        .single { it.reference == "Clock" }
                        .candidates(sites)
                        .single()
                        .name,
                )
            } finally {
                dir.deleteRecursively()
            }
        }
}
