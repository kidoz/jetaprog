plugins {
    id("jetaprog.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets {
        jvmMain {
            dependencies {
                api(projects.core.common)
                implementation(libs.coroutines.core)
                implementation(libs.serialization.json)
                implementation(libs.mongodb.driver)
                implementation(libs.jedis)
                implementation(libs.bundles.jna)
                runtimeOnly(libs.postgresql)
                runtimeOnly(libs.mssql.jdbc)
                runtimeOnly(libs.oracle.jdbc)
                runtimeOnly("${libs.clickhouse.jdbc.get()}:all@jar")
                runtimeOnly(libs.sqlite.jdbc)
                runtimeOnly(libs.maria.jdbc)
                runtimeOnly(libs.starrocks.connector)
            }
        }
        jvmTest {
            dependencies {
                implementation(libs.bundles.testing)
            }
        }
    }
}
