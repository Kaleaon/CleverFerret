package com.universalmedialibrary.data.local

import androidx.room.migration.Migration
import com.universalmedialibrary.data.local.migrations.MigrationRegistry

/**
 * Database migrations for AppDatabase.
 *
 * Each MIGRATION_X_Y is defined in its own file under [migrations/].
 * This object re-exports them so existing call sites continue to compile.
 */
object AppDatabaseMigrations {
    val MIGRATION_20_21: Migration = MigrationRegistry.MIGRATION_20_21
    val MIGRATION_21_22: Migration = MigrationRegistry.MIGRATION_21_22
    val MIGRATION_22_23: Migration = MigrationRegistry.MIGRATION_22_23
    val MIGRATION_23_24: Migration = MigrationRegistry.MIGRATION_23_24
    val MIGRATION_24_25: Migration = MigrationRegistry.MIGRATION_24_25
    val MIGRATION_25_26: Migration = MigrationRegistry.MIGRATION_25_26
    val MIGRATION_26_27: Migration = MigrationRegistry.MIGRATION_26_27
    val MIGRATION_27_28: Migration = MigrationRegistry.MIGRATION_27_28
    val MIGRATION_28_29: Migration = MigrationRegistry.MIGRATION_28_29
    val MIGRATION_29_30: Migration = MigrationRegistry.MIGRATION_29_30
    val MIGRATION_30_31: Migration = MigrationRegistry.MIGRATION_30_31
    val MIGRATION_31_32: Migration = MigrationRegistry.MIGRATION_31_32
    val MIGRATION_32_33: Migration = MigrationRegistry.MIGRATION_32_33
    val MIGRATION_33_34: Migration = MigrationRegistry.MIGRATION_33_34
    val MIGRATION_34_35: Migration = MigrationRegistry.MIGRATION_34_35
    val MIGRATION_35_36: Migration = MigrationRegistry.MIGRATION_35_36
    val MIGRATION_36_37: Migration = MigrationRegistry.MIGRATION_36_37
    val MIGRATION_37_38: Migration = MigrationRegistry.MIGRATION_37_38
    val MIGRATION_38_39: Migration = MigrationRegistry.MIGRATION_38_39
    val MIGRATION_39_40: Migration = MigrationRegistry.MIGRATION_39_40
    val MIGRATION_40_41: Migration = MigrationRegistry.MIGRATION_40_41
    val MIGRATION_41_42: Migration = MigrationRegistry.MIGRATION_41_42
    val MIGRATION_42_43: Migration = MigrationRegistry.MIGRATION_42_43
    val MIGRATION_43_44: Migration = MigrationRegistry.MIGRATION_43_44
    val MIGRATION_44_45: Migration = MigrationRegistry.MIGRATION_44_45
    val MIGRATION_45_46: Migration = MigrationRegistry.MIGRATION_45_46
    val MIGRATION_46_47: Migration = MigrationRegistry.MIGRATION_46_47
    val MIGRATION_47_48: Migration = MigrationRegistry.MIGRATION_47_48
    val MIGRATION_48_49: Migration = MigrationRegistry.MIGRATION_48_49
    val MIGRATION_49_50: Migration = MigrationRegistry.MIGRATION_49_50
    val MIGRATION_50_51: Migration = MigrationRegistry.MIGRATION_50_51
    val MIGRATION_51_52: Migration = MigrationRegistry.MIGRATION_51_52
    val MIGRATION_52_53: Migration = MigrationRegistry.MIGRATION_52_53
    val MIGRATION_53_54: Migration = MigrationRegistry.MIGRATION_53_54
    val MIGRATION_54_55: Migration = MigrationRegistry.MIGRATION_54_55
    val MIGRATION_55_56: Migration = MigrationRegistry.MIGRATION_55_56
    val MIGRATION_56_57: Migration = MigrationRegistry.MIGRATION_56_57
    val MIGRATION_57_58: Migration = MigrationRegistry.MIGRATION_57_58
    val MIGRATION_58_59: Migration = MigrationRegistry.MIGRATION_58_59

    val ALL_MIGRATIONS: Array<Migration> = MigrationRegistry.ALL_MIGRATIONS
}
