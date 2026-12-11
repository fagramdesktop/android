package desu.inugram.core.db

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InuDatabaseMigrationTest {
    private class FakeMigrationOps(
        initialKv: Map<String, String> = emptyMap(),
        initialColumns: Set<String> = emptySet(),
        private val failOnAddColumn: String? = null,
    ) : InuDatabaseMigrationOps {
        val kv = initialKv.toMutableMap()
        val columns = initialColumns.toMutableSet()
        val events = mutableListOf<String>()
        val versionWrites = mutableListOf<Pair<String, String>>()

        override fun readKv(key: String): String? = kv[key]

        override fun writeKv(key: String, value: String) {
            kv[key] = value
            versionWrites.add(key to value)
            events.add("write:$key=$value")
        }

        override fun startMigration() {
            events.add("startMigration")
        }

        override fun createFolderMetaTable() {
            events.add("createFolderMetaTable")
        }

        override fun cleanupPhantomPeekHoles() {
            events.add("cleanupPhantomPeekHoles")
        }

        override fun refetchMisplacedMessages() {
            events.add("refetchMisplacedMessages")
        }

        override fun tableHasColumn(table: String, column: String): Boolean {
            return "$table.$column" in columns
        }

        override fun addColumn(table: String, columnDef: String) {
            val column = columnDef.substringBefore(' ')
            if (failOnAddColumn == column) {
                throw IllegalStateException("simulated failure adding $column")
            }
            columns.add("$table.$column")
            events.add("addColumn:$table.$column")
        }
    }

    @Test
    fun fresh_install_runs_upstream_and_fa_migrations_once_in_order() {
        val ops = FakeMigrationOps()
        val result = InuDatabaseMigration.migrate(ops)

        assertEquals(InuDatabaseMigration.Result(upstreamVersion = 3, faVersion = 1), result)
        assertEquals("3", ops.kv["version"])
        assertEquals("1", ops.kv["fa_version"])
        assertTrue("dialog_filter.type" in ops.columns)
        assertTrue("dialog_filter.local" in ops.columns)
        assertEquals(1, ops.events.count { it == "refetchMisplacedMessages" })
        assertEquals(
            listOf(
                "startMigration",
                "createFolderMetaTable",
                "write:version=1",
                "cleanupPhantomPeekHoles",
                "write:version=2",
                "refetchMisplacedMessages",
                "write:version=3",
                "addColumn:dialog_filter.type",
                "addColumn:dialog_filter.local",
                "write:fa_version=1",
            ),
            ops.events,
        )
    }

    @Test
    fun version_2_without_fa_columns_runs_upstream_v3_and_adds_fa_columns() {
        val ops = FakeMigrationOps(initialKv = mapOf("version" to "2"))
        val result = InuDatabaseMigration.migrate(ops)

        assertEquals(InuDatabaseMigration.Result(upstreamVersion = 3, faVersion = 1), result)
        assertEquals("3", ops.kv["version"])
        assertEquals("1", ops.kv["fa_version"])
        assertTrue("dialog_filter.type" in ops.columns)
        assertTrue("dialog_filter.local" in ops.columns)
        assertEquals(
            listOf(
                "startMigration",
                "refetchMisplacedMessages",
                "write:version=3",
                "addColumn:dialog_filter.type",
                "addColumn:dialog_filter.local",
                "write:fa_version=1",
            ),
            ops.events,
        )
    }

    @Test
    fun version_3_with_fa_columns_and_no_fa_version_runs_catchup_refetch_without_rewriting_version_or_re_adding_columns() {
        val ops = FakeMigrationOps(
            initialKv = mapOf("version" to "3"),
            initialColumns = setOf("dialog_filter.type", "dialog_filter.local"),
        )
        val result = InuDatabaseMigration.migrate(ops)

        assertEquals(InuDatabaseMigration.Result(upstreamVersion = 3, faVersion = 1), result)
        assertEquals("3", ops.kv["version"])
        assertEquals("1", ops.kv["fa_version"])
        assertFalse(ops.versionWrites.any { it.first == "version" })
        assertEquals(
            listOf(
                "startMigration",
                "refetchMisplacedMessages",
                "write:fa_version=1",
            ),
            ops.events,
        )
    }

    @Test
    fun already_migrated_database_is_a_noop() {
        val ops = FakeMigrationOps(
            initialKv = mapOf("version" to "3", "fa_version" to "1"),
            initialColumns = setOf("dialog_filter.type", "dialog_filter.local"),
        )
        val result = InuDatabaseMigration.migrate(ops)

        assertEquals(InuDatabaseMigration.Result(upstreamVersion = 3, faVersion = 1), result)
        assertTrue(ops.events.isEmpty())
    }

    @Test
    fun failure_during_fa_migration_does_not_advance_fa_version_and_retries_idempotently() {
        val failingOps = FakeMigrationOps(
            initialKv = mapOf("version" to "3"),
            failOnAddColumn = "local",
        )
        assertFailsWith<IllegalStateException> {
            InuDatabaseMigration.migrate(failingOps)
        }
        assertEquals(null, failingOps.kv["fa_version"])
        assertTrue("dialog_filter.type" in failingOps.columns)
        assertFalse("dialog_filter.local" in failingOps.columns)

        val retryOps = FakeMigrationOps(
            initialKv = failingOps.kv,
            initialColumns = failingOps.columns,
        )
        val result = InuDatabaseMigration.migrate(retryOps)
        assertEquals(InuDatabaseMigration.Result(upstreamVersion = 3, faVersion = 1), result)
        assertEquals("1", retryOps.kv["fa_version"])
        assertTrue("dialog_filter.local" in retryOps.columns)
        assertEquals(
            listOf(
                "startMigration",
                "refetchMisplacedMessages",
                "addColumn:dialog_filter.local",
                "write:fa_version=1",
            ),
            retryOps.events,
        )
    }
}
