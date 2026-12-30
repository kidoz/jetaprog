package su.kidoz.jetaprog.app.database

import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.SqlCommand

internal enum class StructurePage { DETAILS, DIAGRAM, DEPENDENCIES, DEFINITION }

/** A direct dependency is identified by its direction, kind, schema, object and evidence. */
internal fun TableStructure.dependencyCommand(): SqlCommand {
    val dialect = profile.dialect
    require(dialect.supportsDiagram)
    val sql =
        when (dialect) {
            DatabaseDialect.POSTGRESQL -> pgDependencies
            DatabaseDialect.SQLITE -> sqliteDependencies
            DatabaseDialect.MYSQL -> mysqlDependencies + mysqlViews
            else -> mysqlDependencies
        }
    val values = mapOf("object_name" to table.name)
    val args = if (dialect == DatabaseDialect.SQLITE) values else values + ("owner" to schema.name)
    return SqlCommand(sql + "\nORDER BY 1,2,3,4,5 LIMIT 501", args)
}

private val pgDependencies =
    """
    WITH objects AS (
      SELECT c.oid, n.nspname AS ns, c.relname AS obj FROM pg_catalog.pg_class c
      JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
    ), root AS (SELECT oid FROM objects WHERE ns=:owner AND obj=:object_name),
    edges AS (
      SELECT k.conrelid AS src, k.confrelid AS dest, 'Foreign key' AS kind, k.conname::text AS evidence
      FROM pg_catalog.pg_constraint k WHERE k.contype='f'
      UNION
      SELECT r.ev_class, d.refobjid, 'View reference', 'Rewrite rule'
      FROM pg_catalog.pg_rewrite r JOIN pg_catalog.pg_depend d ON d.objid=r.oid
      WHERE d.classid='pg_catalog.pg_rewrite'::regclass AND d.refclassid='pg_catalog.pg_class'::regclass
        AND r.ev_class<>d.refobjid AND r.rulename='_RETURN'
    )
    SELECT 'Uses', e.kind, o.ns, o.obj, e.evidence FROM edges e
    JOIN root ON root.oid=e.src JOIN objects o ON o.oid=e.dest
    UNION ALL
    SELECT 'Used by', e.kind, o.ns, o.obj, e.evidence FROM edges e
    JOIN root ON root.oid=e.dest JOIN objects o ON o.oid=e.src
    UNION ALL
    SELECT 'Used by','Trigger',o.ns,t.tgname,pg_catalog.pg_get_triggerdef(t.oid)
    FROM pg_catalog.pg_trigger t JOIN root ON t.tgrelid=root.oid JOIN objects o ON root.oid=o.oid
    WHERE NOT t.tgisinternal
    """.trimIndent()

private val mysqlDependencies =
    """
    SELECT DISTINCT 'Uses','Foreign key',REFERENCED_TABLE_SCHEMA,REFERENCED_TABLE_NAME,CONSTRAINT_NAME
    FROM information_schema.KEY_COLUMN_USAGE
    WHERE TABLE_SCHEMA=:owner AND TABLE_NAME=:object_name AND REFERENCED_TABLE_NAME IS NOT NULL
    UNION ALL
    SELECT DISTINCT 'Used by','Foreign key',TABLE_SCHEMA,TABLE_NAME,CONSTRAINT_NAME
    FROM information_schema.KEY_COLUMN_USAGE
    WHERE REFERENCED_TABLE_SCHEMA=:owner AND REFERENCED_TABLE_NAME=:object_name
    UNION ALL
    SELECT 'Used by','Trigger',TRIGGER_SCHEMA,TRIGGER_NAME,CONCAT(ACTION_TIMING,' ',EVENT_MANIPULATION)
    FROM information_schema.TRIGGERS WHERE EVENT_OBJECT_SCHEMA=:owner AND EVENT_OBJECT_TABLE=:object_name
    """.trimIndent()

private val mysqlViews =
    "\n" +
        """
        UNION ALL
        SELECT 'Used by','View reference',VIEW_SCHEMA,VIEW_NAME,'View definition'
        FROM information_schema.VIEW_TABLE_USAGE WHERE TABLE_SCHEMA=:owner AND TABLE_NAME=:object_name
        UNION ALL
        SELECT 'Uses','View reference',TABLE_SCHEMA,TABLE_NAME,'View definition'
        FROM information_schema.VIEW_TABLE_USAGE WHERE VIEW_SCHEMA=:owner AND VIEW_NAME=:object_name
        """.trimIndent()

private val sqliteDependencies =
    """
    SELECT DISTINCT 'Uses','Foreign key','main',k."table",'FK ' || k.id
    FROM pragma_foreign_key_list(:object_name, 'main') k
    UNION ALL
    SELECT DISTINCT 'Used by','Foreign key','main',t.name,'FK ' || k.id
    FROM main.sqlite_schema t JOIN pragma_foreign_key_list(t.name, 'main') k
    WHERE t.type='table' AND k."table"=:object_name COLLATE NOCASE
    UNION ALL
    SELECT 'Used by','Trigger','main',name,sql FROM main.sqlite_schema
    WHERE type='trigger' AND tbl_name=:object_name COLLATE NOCASE
    """.trimIndent()
