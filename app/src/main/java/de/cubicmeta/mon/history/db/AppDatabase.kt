package de.cubicmeta.mon.history.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BucketEntity::class, GaugeBucketEntity::class, SeriesBucketEntity::class,
        BtDevice::class, BtSession::class, BtBattery::class,
        AlarmEntity::class,
        SpeedTestEntity::class,
        IndicatorOffPeriod::class,
    ],
    version = 10,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bucketDao(): BucketDao
    abstract fun gaugeBucketDao(): GaugeBucketDao
    abstract fun seriesBucketDao(): SeriesBucketDao
    abstract fun bluetoothDao(): BluetoothDao
    abstract fun alarmDao(): AlarmDao
    abstract fun speedTestDao(): SpeedTestDao
    abstract fun indicatorOffDao(): IndicatorOffDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "history.db")
                .addMigrations(*MIGRATIONS)
                .build()

        /** Internal for the migration test; the app only uses [create]. */
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS gauge_bucket (
                        tier INTEGER NOT NULL,
                        start_ms INTEGER NOT NULL,
                        cpu_weighted_permille_ms INTEGER NOT NULL,
                        cpu_weight_ms INTEGER NOT NULL,
                        cpu_peak_permille INTEGER NOT NULL,
                        mem_weighted_kb_ms INTEGER NOT NULL,
                        mem_weight_ms INTEGER NOT NULL,
                        mem_peak_kb INTEGER NOT NULL,
                        PRIMARY KEY (tier, start_ms)
                    )
                    """.trimIndent(),
                )
            }
        }

        /**
         * Drops the CPU columns. Rebuilding the table by hand: ALTER TABLE ... DROP COLUMN needs
         * SQLite 3.35, which the older devices at minSdk 26 do not ship.
         */
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE gauge_bucket_new (
                        tier INTEGER NOT NULL,
                        start_ms INTEGER NOT NULL,
                        mem_weighted_kb_ms INTEGER NOT NULL,
                        mem_weight_ms INTEGER NOT NULL,
                        mem_peak_kb INTEGER NOT NULL,
                        PRIMARY KEY (tier, start_ms)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO gauge_bucket_new (tier, start_ms, mem_weighted_kb_ms, mem_weight_ms, mem_peak_kb)
                    SELECT tier, start_ms, mem_weighted_kb_ms, mem_weight_ms, mem_peak_kb FROM gauge_bucket
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE gauge_bucket")
                db.execSQL("ALTER TABLE gauge_bucket_new RENAME TO gauge_bucket")
            }
        }

        /**
         * Adds the memory split columns. Old rows keep a 0 split weight, which the model reads
         * as "no split" rather than as an all-zero split.
         */
        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (column in SPLIT_COLUMNS) {
                    db.execSQL("ALTER TABLE gauge_bucket ADD COLUMN $column INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        /**
         * Adds the generic series table (battery, CPU, signal, …). The index name must match
         * the one Room derives from the entity, or the schema validation fails.
         */
        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS series_bucket (
                        series_id INTEGER NOT NULL,
                        tier INTEGER NOT NULL,
                        start_ms INTEGER NOT NULL,
                        weighted_value_ms INTEGER NOT NULL,
                        weight_ms INTEGER NOT NULL,
                        min_value INTEGER NOT NULL,
                        max_value INTEGER NOT NULL,
                        PRIMARY KEY (series_id, tier, start_ms)
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_series_bucket_tier_start_ms ON series_bucket (tier, start_ms)")
            }
        }

        /** Adds the Bluetooth tables: devices, connection sessions and reported battery levels. */
        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                BLUETOOTH_TABLES.forEach(db::execSQL)
            }
        }

        /** Adds the alarms; the statement matches the exported schema 7.json. */
        internal val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `alarm` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `metric` TEXT NOT NULL, " +
                        "`lower` INTEGER, `upper` INTEGER, `min_duration_ms` INTEGER NOT NULL, `repeat_every_ms` INTEGER, " +
                        "`enabled` INTEGER NOT NULL, `firing` INTEGER NOT NULL, `last_notified_ms` INTEGER)",
                )
            }
        }

        /** Adds the table of manually started speed tests. */
        internal val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(SPEED_TEST_TABLE)
            }
        }

        /** Adds the periods in which an indicator was switched off. */
        internal val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `indicator_off` (`indicator` TEXT NOT NULL, `start_ms` INTEGER NOT NULL, " +
                        "`end_ms` INTEGER, PRIMARY KEY(`indicator`, `start_ms`))",
                )
            }
        }

        /** Adds the network name (Wi-Fi name or a typed one) to the speed test results. */
        internal val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `speed_test` ADD COLUMN `network_name` TEXT")
            }
        }

        internal val MIGRATIONS = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9,
            MIGRATION_9_10,
        )

        /** Copied from the exported schema 8.json, so Room's validation accepts the result. */
        private const val SPEED_TEST_TABLE =
            "CREATE TABLE IF NOT EXISTS `speed_test` (`time_ms` INTEGER NOT NULL, `provider` INTEGER NOT NULL, " +
                "`server` TEXT NOT NULL, `transport` INTEGER NOT NULL, `ping_us` INTEGER, `jitter_us` INTEGER, " +
                "`down_bps` INTEGER, `up_bps` INTEGER, `down_bytes` INTEGER NOT NULL, `up_bytes` INTEGER NOT NULL, " +
                "PRIMARY KEY(`time_ms`))"

        /** Copied from the exported schema 6.json, so Room's validation accepts the result. */
        private val BLUETOOTH_TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS `bt_device` (`address` TEXT NOT NULL, `name` TEXT, `alias` TEXT, " +
                "`major_class` INTEGER, `type` INTEGER NOT NULL, `bonded` INTEGER NOT NULL, `profiles` INTEGER NOT NULL, " +
                "`first_seen_ms` INTEGER NOT NULL, `last_connected_ms` INTEGER, `last_disconnected_ms` INTEGER, " +
                "`last_battery` INTEGER, `last_battery_ms` INTEGER, `last_seen_ms` INTEGER, PRIMARY KEY(`address`))",
            "CREATE TABLE IF NOT EXISTS `bt_session` (`address` TEXT NOT NULL, `start_ms` INTEGER NOT NULL, " +
                "`end_ms` INTEGER, PRIMARY KEY(`address`, `start_ms`))",
            "CREATE INDEX IF NOT EXISTS `index_bt_session_end_ms` ON `bt_session` (`end_ms`)",
            "CREATE TABLE IF NOT EXISTS `bt_battery` (`address` TEXT NOT NULL, `time_ms` INTEGER NOT NULL, " +
                "`level` INTEGER NOT NULL, PRIMARY KEY(`address`, `time_ms`))",
        )

        internal val SPLIT_COLUMNS = listOf(
            "split_weight_ms", "total_kb_ms", "free_kb_ms", "cache_kb_ms",
            "mapped_kb_ms", "anon_kb_ms", "kernel_kb_ms", "android_peak_kb",
        )
    }
}
