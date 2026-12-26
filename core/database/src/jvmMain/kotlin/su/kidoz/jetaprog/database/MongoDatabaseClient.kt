package su.kidoz.jetaprog.database

import com.mongodb.MongoClientSettings
import com.mongodb.MongoCredential
import com.mongodb.ServerAddress
import com.mongodb.client.MongoClients
import com.mongodb.client.MongoIterable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.bson.BsonDocument
import java.util.concurrent.TimeUnit

internal class MongoDatabaseClient(
    private val profile: DatabaseConnectionProfile,
    credential: DatabaseCredential,
) : NativeDatabase {
    private val client = MongoClients.create(profile.mongoSettings(credential))
    private val database = client.getDatabase(profile.database)

    override fun close() = client.close()

    override fun testConnection(): DatabaseConnectionInfo {
        database.runCommand(BsonDocument.parse("""{"ping":1}"""))
        return DatabaseConnectionInfo("MongoDB", "", "MongoDB Java Driver")
    }

    override fun introspect(limit: Int): List<DatabaseSchema> =
        database.listCollectionNames().iterator().use { cursor ->
            profile.objectTree(cursor.asSequence().take(limit).toList(), "COLLECTION")
        }

    override fun execute(
        command: String,
        rowLimit: Int,
    ): DatabaseQueryResult {
        val result = NativeResult(rowLimit)
        val query = parseMongoCommand(command)
        val operation = query.firstKey
        if (operation == "ping") return result.value(testConnection().productName)
        if (operation == "listCollections") {
            return database.listCollectionNames().grid(result, "collection") { it }
        }
        val collection = database.getCollection(query.getString(operation).value, BsonDocument::class.java)
        val filter = query.getDocument("filter", BsonDocument())
        return when (operation) {
            "find" -> {
                val limit = query.getInt32("limit", null)?.value ?: 0
                require(limit >= 0) { "Use a nonnegative limit" }
                val find = collection.find(filter).limit(if (limit in 1..rowLimit) limit else rowLimit + 1)
                if ("sort" in query) find.sort(query.getDocument("sort"))
                if ("projection" in query) find.projection(query.getDocument("projection"))
                if ("skip" in query) find.skip(query.getInt32("skip").value)
                find.grid(result, "document") { it.toJson() }
            }

            "count" -> {
                result.value(collection.countDocuments(query.getDocument("query", BsonDocument())))
            }

            else -> {
                require(!profile.readOnly) { "This MongoDB connection is read-only" }
                when (operation) {
                    "insertOne" -> {
                        result.value(collection.insertOne(query.getDocument("document")).insertedId)
                    }

                    "updateOne" -> {
                        result
                            .value(
                                collection
                                    .updateOne(query.getDocument("filter"), query.getDocument("update"))
                                    .modifiedCount,
                            )
                    }

                    "deleteOne" -> {
                        result.value(collection.deleteOne(query.getDocument("filter")).deletedCount)
                    }

                    else -> {
                        error("Unsupported MongoDB operation")
                    }
                }
            }
        }
    }

    private fun <T : Any> MongoIterable<T>.grid(
        result: NativeResult,
        label: String,
        render: (T) -> String,
    ): DatabaseQueryResult =
        iterator().use { cursor ->
            result.rows(listOf(label), cursor.asSequence().map { listOf(render(it)) })
        }
}

private val mongoOptions =
    mapOf(
        "ping" to emptySet(),
        "listCollections" to emptySet(),
        "find" to setOf("filter", "projection", "sort", "skip", "limit"),
        "count" to setOf("query"),
        "insertOne" to setOf("document"),
        "updateOne" to setOf("filter", "update"),
        "deleteOne" to setOf("filter"),
    )

internal fun parseMongoCommand(command: String): BsonDocument {
    // Check the whole input, including trailing tokens, before decoding MongoDB Extended JSON.
    val json = Json.parseToJsonElement(command).jsonObject
    val operation = json.keys.firstOrNull()
    val options = requireNotNull(mongoOptions[operation]) { "Use one of ${mongoOptions.keys.joinToString()}" }
    require(json.keys.drop(1).all { it in options }) { "Unexpected option for $operation" }
    return BsonDocument.parse(json.toString())
}

private fun DatabaseConnectionProfile.mongoSettings(credential: DatabaseCredential): MongoClientSettings {
    require(username.isNotBlank() || !credential.hasPassword) { "Enter a MongoDB username with the password" }
    val timeout = connectTimeoutSeconds.toLong()
    val settings =
        MongoClientSettings
            .builder()
            .applyToClusterSettings {
                it.hosts(listOf(ServerAddress(host, port))).serverSelectionTimeout(timeout, TimeUnit.SECONDS)
            }.applyToSocketSettings {
                it.connectTimeout(timeout, TimeUnit.SECONDS).readTimeout(timeout, TimeUnit.SECONDS)
            }.applyToSslSettings { it.enabled(sslMode == DatabaseSslMode.VERIFY_FULL) }
    if (username.isNotBlank()) {
        settings.credential(MongoCredential.createCredential(username, authSource, credential.value.toCharArray()))
    }
    return settings.build()
}
