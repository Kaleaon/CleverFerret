package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private const val MIGRATION_52_53_START = 52
private const val MIGRATION_52_53_END = 53

/**
 * Migration from version 52 to 53.
 * Adds persistent scan checkpoint store tables:
 * - scan_sessions
 * - scan_work_items
 * - scan_cursor_checkpoints
 * - scan_mutation_journals
 */
val MIGRATION_52_53: Migration = object : Migration(MIGRATION_52_53_START, MIGRATION_52_53_END) {
    override fun migrate(database: SupportSQLiteDatabase) {
        createScanSessionsTable(database)
        createScanWorkItemsTable(database)
        createScanCursorCheckpointsTable(database)
        createScanMutationJournalsTable(database)
    }
}

private fun createScanSessionsTable(database: SupportSQLiteDatabase) {
    database.execSQL(
        """
        CREATE TABLE IF NOT EXISTS `scan_sessions` (
            `sessionId` TEXT NOT NULL,
            `scanRoot` TEXT NOT NULL,
            `libraryId` INTEGER,
            `scanType` TEXT NOT NULL,
            `startedAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            `completedAt` INTEGER,
            `status` TEXT NOT NULL,
            `totalEstimatedItems` INTEGER NOT NULL,
            `processedItems` INTEGER NOT NULL,
            `configVersion` INTEGER NOT NULL,
            `targetModelVersion` INTEGER NOT NULL,
            PRIMARY KEY(`sessionId`)
        )
        """.trimIndent()
    )
    database.execSQL("CREATE INDEX IF NOT EXISTS `index_scan_sessions_status` ON `scan_sessions` (`status`)")
    database.execSQL("CREATE INDEX IF NOT EXISTS `index_scan_sessions_updatedAt` ON `scan_sessions` (`updatedAt`)")
    database.execSQL("CREATE INDEX IF NOT EXISTS `index_scan_sessions_scanRoot` ON `scan_sessions` (`scanRoot`)")
}

private fun createScanWorkItemsTable(database: SupportSQLiteDatabase) {
    database.execSQL(
        """
        CREATE TABLE IF NOT EXISTS `scan_work_items` (
            `workItemId` TEXT NOT NULL,
            `sessionId` TEXT NOT NULL,
            `partitionKey` TEXT NOT NULL,
            `contentRangeStart` TEXT,
            `contentRangeEnd` TEXT,
            `status` TEXT NOT NULL,
            `workerId` TEXT,
            `leaseExpiresAt` INTEGER,
            `retryCount` INTEGER NOT NULL,
            `maxRetries` INTEGER NOT NULL,
            `nextAttemptAt` INTEGER,
            `processedCount` INTEGER NOT NULL,
            `totalCount` INTEGER NOT NULL,
            `lastEntryKey` TEXT,
            `lastError` TEXT,
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            PRIMARY KEY(`workItemId`)
        )
        """.trimIndent()
    )
    database.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_scan_work_items_sessionId_status` ON `scan_work_items` (`sessionId`, `status`)"
    )
    database.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_scan_work_items_status_leaseExpiresAt` ON `scan_work_items` (`status`, `leaseExpiresAt`)"
    )
    database.execSQL(
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_scan_work_items_sessionId_partitionKey` " +
            "ON `scan_work_items` (`sessionId`, `partitionKey`)"
    )
}

private fun createScanCursorCheckpointsTable(database: SupportSQLiteDatabase) {
    database.execSQL(
        """
        CREATE TABLE IF NOT EXISTS `scan_cursor_checkpoints` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `sessionId` TEXT NOT NULL,
            `cursorType` TEXT NOT NULL,
            `cursorValue` TEXT NOT NULL,
            `highWatermark` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            `version` INTEGER NOT NULL
        )
        """.trimIndent()
    )
    database.execSQL(
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_scan_cursor_checkpoints_sessionId_cursorType` " +
            "ON `scan_cursor_checkpoints` (`sessionId`, `cursorType`)"
    )
    database.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_scan_cursor_checkpoints_sessionId` ON `scan_cursor_checkpoints` (`sessionId`)"
    )
    database.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_scan_cursor_checkpoints_updatedAt` ON `scan_cursor_checkpoints` (`updatedAt`)"
    )
}

private fun createScanMutationJournalsTable(database: SupportSQLiteDatabase) {
    database.execSQL(
        """
        CREATE TABLE IF NOT EXISTS `scan_mutation_journals` (
            `sequenceNumber` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `sessionId` TEXT NOT NULL,
            `workItemId` TEXT NOT NULL,
            `idempotencyKey` TEXT NOT NULL,
            `entityPath` TEXT NOT NULL,
            `contentHash` TEXT,
            `mutationType` TEXT NOT NULL,
            `mediaItemId` INTEGER,
            `createdAt` INTEGER NOT NULL
        )
        """.trimIndent()
    )
    database.execSQL(
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_scan_mutation_journals_idempotencyKey` " +
            "ON `scan_mutation_journals` (`idempotencyKey`)"
    )
    database.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_scan_mutation_journals_sessionId_sequenceNumber` " +
            "ON `scan_mutation_journals` (`sessionId`, `sequenceNumber`)"
    )
    database.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_scan_mutation_journals_workItemId` ON `scan_mutation_journals` (`workItemId`)"
    )
}
