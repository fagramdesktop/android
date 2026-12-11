package desu.inugram.core.db

interface InuDatabaseMigrationOps {
    fun readKv(key: String): String?
    fun writeKv(key: String, value: String)
    fun startMigration()
    fun createFolderMetaTable()
    fun cleanupPhantomPeekHoles()
    fun refetchMisplacedMessages()
    fun tableHasColumn(table: String, column: String): Boolean
    fun addColumn(table: String, columnDef: String)
}

object InuDatabaseMigration {
    const val UPSTREAM_VERSION = 3
    const val FA_VERSION = 1
    const val KV_VERSION = "version"
    const val KV_FA_VERSION = "fa_version"

    data class Result(val upstreamVersion: Int, val faVersion: Int)

    fun migrate(ops: InuDatabaseMigrationOps): Result {
        var version = ops.readKv(KV_VERSION)?.toIntOrNull() ?: 0
        var faVersion = ops.readKv(KV_FA_VERSION)?.toIntOrNull() ?: 0

        if (version < UPSTREAM_VERSION || faVersion < FA_VERSION) {
            ops.startMigration()
        }

        var ranMisplacedRefetch = false

        if (version == 0) {
            ops.createFolderMetaTable()
            ops.writeKv(KV_VERSION, "1")
            version = 1
        }

        // fixup broken holes caused by older phantom-peek-dialogs.patch
        if (version == 1) {
            ops.cleanupPhantomPeekHoles()
            ops.writeKv(KV_VERSION, "2")
            version = 2
        }

        // fixup posts overwritten by scheduled messages/quick replies with the same id (stock bug)
        if (version == 2) {
            ops.refetchMisplacedMessages()
            ranMisplacedRefetch = true
            ops.writeKv(KV_VERSION, "3")
            version = 3
        }

        // FAgram migrations under a separate key so upstream's version key never collides.
        // For existing FAgram v13.4.4-62 installs (version == 3, fa_version == 0), run the
        // idempotent misplaced-messages repair once alongside the idempotent dialog_filter check.
        if (faVersion == 0) {
            if (version == UPSTREAM_VERSION && !ranMisplacedRefetch) {
                ops.refetchMisplacedMessages()
                ranMisplacedRefetch = true
            }
            if (!ops.tableHasColumn("dialog_filter", "type")) {
                ops.addColumn("dialog_filter", "type INTEGER DEFAULT 0")
            }
            if (!ops.tableHasColumn("dialog_filter", "local")) {
                ops.addColumn("dialog_filter", "local INTEGER DEFAULT 0")
            }
            ops.writeKv(KV_FA_VERSION, "1")
            faVersion = 1
        }

        return Result(version, faVersion)
    }
}
