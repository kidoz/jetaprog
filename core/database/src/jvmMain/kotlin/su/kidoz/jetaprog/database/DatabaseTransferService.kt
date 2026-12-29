package su.kidoz.jetaprog.database

/** Dedicated transfer operations. The caller owns progress reporting and publishing the final file. */
public interface DatabaseTransferService {
    /** Read one generated table SELECT in order, without clipping values to the grid display limit. */
    public suspend fun streamRows(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        command: SqlCommand,
        columns: List<String>,
        consume: (List<String?>) -> Unit,
    )

    /** Insert bound fields on the owning PostgreSQL transaction without committing it. */
    public suspend fun insertRows(
        profile: DatabaseConnectionProfile,
        token: String,
        schema: String,
        table: String,
        columns: List<String>,
        rows: List<List<String?>>,
        progress: (Int) -> Unit,
    )
}

internal const val TRANSFER_BATCH = 256

internal val DatabaseDialect.canStream: Boolean
    get() =
        this == DatabaseDialect.POSTGRESQL || this == DatabaseDialect.SQLITE ||
            this == DatabaseDialect.MYSQL || this == DatabaseDialect.MARIADB

/** Preserve full text and binary values. Keep no buffers from previous rows. */
internal fun java.sql.ResultSet.transferCell(index: Int): String? =
    when (val value = getObject(index)) {
        null -> {
            null
        }

        is ByteArray -> {
            "0x" +
                java.util.HexFormat
                    .of()
                    .formatHex(value)
        }

        else -> {
            getString(index)
        }
    }
