package de.cubicmeta.mon.history.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The first build shipped the database at version 1; upgrading to version 9 runs
 * MIGRATION_1_2 (adds gauge_bucket), MIGRATION_2_3 (drops the CPU columns), MIGRATION_3_4
 * (adds the memory split columns), MIGRATION_4_5 (adds the generic series table), MIGRATION_5_6
 * (adds the Bluetooth tables), MIGRATION_6_7 (adds the alarms), MIGRATION_7_8 (adds the speed
 * tests) and MIGRATION_8_9 (adds the indicator off periods). A missing or broken migration
 * crashes the app at startup, so every step is validated here against the exported schema JSONs
 * (app/schemas). Runs on
 * the JVM via Robolectric — no device needed.
 */
@RunWith(AndroidJUnit4::class)
// Pinned so the test runs on the android-all image the JDK 17 toolchain can load.
@Config(sdk = [34])
class AppDatabaseMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    @Test
    fun migrate1to2addsTheGaugeTableAndKeepsTheBuckets() {
        helper.createDatabase(DB_NAME, 1).apply {
            execSQL(
                "INSERT INTO bucket (tier, start_ms, rx_mobile, tx_mobile, rx_other, tx_other, peak_rx_bps, peak_tx_bps) " +
                    "VALUES (0, 1000, 10, 20, 30, 40, 50, 60)",
            )
            close()
        }
        val migrated = helper.runMigrationsAndValidate(DB_NAME, 2, true, AppDatabase.MIGRATION_1_2)
        try {
            migrated.query("SELECT rx_other FROM bucket WHERE tier = 0 AND start_ms = 1000").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(30, c.getInt(0))
            }
            migrated.query("SELECT COUNT(*) FROM gauge_bucket").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun migrate2to3dropsTheCpuColumnsAndKeepsTheGaugeRows() {
        helper.createDatabase(DB_NAME, 2).apply {
            execSQL(
                "INSERT INTO gauge_bucket (tier, start_ms, cpu_weighted_permille_ms, cpu_weight_ms, cpu_peak_permille, " +
                    "mem_weighted_kb_ms, mem_weight_ms, mem_peak_kb) VALUES (0, 1000, 11, 12, 13, 100, 200, 300)",
            )
            close()
        }
        val migrated = helper.runMigrationsAndValidate(DB_NAME, 3, true, AppDatabase.MIGRATION_2_3)
        try {
            migrated.query("SELECT mem_weighted_kb_ms, mem_weight_ms, mem_peak_kb FROM gauge_bucket WHERE tier = 0 AND start_ms = 1000").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(100, c.getInt(0))
                assertEquals(200, c.getInt(1))
                assertEquals(300, c.getInt(2))
            }
            // The CPU columns must be gone from the live table.
            migrated.query("PRAGMA table_info(gauge_bucket)").use { c ->
                val columns = mutableListOf<String>()
                while (c.moveToNext()) columns += c.getString(1)
                assertTrue(columns.contains("mem_peak_kb"))
                assertTrue(columns.none { it.startsWith("cpu_") })
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun migrate1to3keepsTrafficThroughBothSteps() {
        helper.createDatabase(DB_NAME, 1).apply {
            execSQL(
                "INSERT INTO bucket (tier, start_ms, rx_mobile, tx_mobile, rx_other, tx_other, peak_rx_bps, peak_tx_bps) " +
                    "VALUES (5, 2000, 1, 2, 3, 4, 5, 6)",
            )
            close()
        }
        val migrated = helper.runMigrationsAndValidate(
            DB_NAME, 3, true, AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3,
        )
        try {
            migrated.query("SELECT rx_mobile FROM bucket WHERE tier = 5 AND start_ms = 2000").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun migrate3to4addsZeroedSplitColumnsAndKeepsTheGaugeRows() {
        helper.createDatabase(DB_NAME, 3).apply {
            execSQL(
                "INSERT INTO gauge_bucket (tier, start_ms, mem_weighted_kb_ms, mem_weight_ms, mem_peak_kb) " +
                    "VALUES (2, 3000, 100, 200, 300)",
            )
            close()
        }
        val migrated = helper.runMigrationsAndValidate(DB_NAME, 4, true, AppDatabase.MIGRATION_3_4)
        try {
            val columns = AppDatabase.SPLIT_COLUMNS.joinToString(", ")
            migrated.query("SELECT mem_weighted_kb_ms, $columns FROM gauge_bucket WHERE tier = 2 AND start_ms = 3000").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(100, c.getInt(0))
                // Old rows get a 0 split weight, which the model reads as "no split".
                for (i in AppDatabase.SPLIT_COLUMNS.indices) assertEquals(AppDatabase.SPLIT_COLUMNS[i], 0, c.getInt(i + 1))
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun migrate4to5addsTheSeriesTableWithItsIndexAndKeepsTheGaugeRows() {
        helper.createDatabase(DB_NAME, 4).apply {
            execSQL(
                "INSERT INTO gauge_bucket (tier, start_ms, mem_weighted_kb_ms, mem_weight_ms, mem_peak_kb, " +
                    AppDatabase.SPLIT_COLUMNS.joinToString(", ") + ") VALUES (2, 3000, 100, 200, 300, 0, 0, 0, 0, 0, 0, 0, 0)",
            )
            close()
        }
        // runMigrationsAndValidate also checks the index against the exported schema.
        val migrated = helper.runMigrationsAndValidate(DB_NAME, 5, true, AppDatabase.MIGRATION_4_5)
        try {
            migrated.query("SELECT mem_peak_kb FROM gauge_bucket WHERE tier = 2 AND start_ms = 3000").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(300, c.getInt(0))
            }
            migrated.execSQL(
                "INSERT INTO series_bucket (series_id, tier, start_ms, weighted_value_ms, weight_ms, min_value, max_value) " +
                    "VALUES (1, 0, 1000, 80000, 1000, 80, 80)",
            )
            migrated.query("SELECT COUNT(*) FROM series_bucket WHERE tier = 0 AND start_ms >= 0").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun migrate5to6addsTheBluetoothTablesAndKeepsTheSeries() {
        helper.createDatabase(DB_NAME, 5).apply {
            execSQL(
                "INSERT INTO series_bucket (series_id, tier, start_ms, weighted_value_ms, weight_ms, min_value, max_value) " +
                    "VALUES (1, 0, 1000, 80000, 1000, 80, 80)",
            )
            close()
        }
        // Validates the three tables and the session index against the exported schema 6.
        val migrated = helper.runMigrationsAndValidate(DB_NAME, 6, true, AppDatabase.MIGRATION_5_6)
        try {
            migrated.query("SELECT max_value FROM series_bucket WHERE series_id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(80, c.getInt(0))
            }
            migrated.execSQL(
                "INSERT INTO bt_device (address, type, bonded, profiles, first_seen_ms) VALUES ('AA:BB', 1, 1, 0, 5)",
            )
            migrated.execSQL("INSERT INTO bt_session (address, start_ms, end_ms) VALUES ('AA:BB', 5, NULL)")
            migrated.execSQL("INSERT INTO bt_battery (address, time_ms, level) VALUES ('AA:BB', 6, 80)")
            migrated.query("SELECT COUNT(*) FROM bt_session WHERE end_ms IS NULL").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun migrate6to7addsTheAlarmTable() {
        helper.createDatabase(DB_NAME, 6).close()
        val migrated = helper.runMigrationsAndValidate(DB_NAME, 7, true, AppDatabase.MIGRATION_6_7)
        try {
            migrated.execSQL(
                "INSERT INTO alarm (metric, lower, upper, min_duration_ms, repeat_every_ms, enabled, firing, last_notified_ms) " +
                    "VALUES ('BATTERY_LEVEL', 20, NULL, 60000, NULL, 1, 0, NULL)",
            )
            migrated.query("SELECT id, lower FROM alarm").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
                assertEquals(20, c.getInt(1))
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun migrate7to8addsTheSpeedTestTableAndKeepsTheAlarms() {
        helper.createDatabase(DB_NAME, 7).apply {
            execSQL(
                "INSERT INTO alarm (metric, lower, upper, min_duration_ms, repeat_every_ms, enabled, firing, last_notified_ms) " +
                    "VALUES ('BATTERY_LEVEL', 20, NULL, 60000, NULL, 1, 0, NULL)",
            )
            close()
        }
        val migrated = helper.runMigrationsAndValidate(DB_NAME, 8, true, AppDatabase.MIGRATION_7_8)
        try {
            migrated.query("SELECT COUNT(*) FROM alarm").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            migrated.execSQL(
                "INSERT INTO speed_test (time_ms, provider, server, transport, ping_us, jitter_us, down_bps, up_bps, down_bytes, up_bytes) " +
                    "VALUES (1000, 2, 'speed.cloudflare.com', 1, 12000, NULL, 90000000, NULL, 5, 0)",
            )
            migrated.query("SELECT server, up_bps FROM speed_test").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("speed.cloudflare.com", c.getString(0))
                assertTrue(c.isNull(1))
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun migrate8to9addsTheOffPeriodsAndKeepsTheSpeedTests() {
        helper.createDatabase(DB_NAME, 8).apply {
            execSQL(
                "INSERT INTO speed_test (time_ms, provider, server, transport, ping_us, jitter_us, down_bps, up_bps, down_bytes, up_bytes) " +
                    "VALUES (1000, 2, 'speed.cloudflare.com', 1, 12000, NULL, 90000000, NULL, 5, 0)",
            )
            close()
        }
        val migrated = helper.runMigrationsAndValidate(DB_NAME, 9, true, AppDatabase.MIGRATION_8_9)
        try {
            migrated.query("SELECT COUNT(*) FROM speed_test").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            migrated.execSQL("INSERT INTO indicator_off (indicator, start_ms, end_ms) VALUES ('BATTERY', 10, NULL)")
            migrated.query("SELECT COUNT(*) FROM indicator_off WHERE end_ms IS NULL").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun migrate9to10addsTheNetworkNameAndKeepsTheSpeedTests() {
        helper.createDatabase(DB_NAME, 9).apply {
            execSQL(
                "INSERT INTO speed_test (time_ms, provider, server, transport, ping_us, jitter_us, down_bps, up_bps, down_bytes, up_bytes) " +
                    "VALUES (1000, 2, 'speed.cloudflare.com', 1, 12000, NULL, 90000000, NULL, 5, 0)",
            )
            close()
        }
        val migrated = helper.runMigrationsAndValidate(DB_NAME, 10, true, AppDatabase.MIGRATION_9_10)
        try {
            // The result of a provider that is no longer offered stays, without a name.
            migrated.query("SELECT server, provider, network_name FROM speed_test").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("speed.cloudflare.com", c.getString(0))
                assertEquals(2, c.getInt(1))
                assertTrue(c.isNull(2))
            }
            migrated.execSQL("UPDATE speed_test SET network_name = 'Office' WHERE time_ms = 1000")
            migrated.query("SELECT network_name FROM speed_test").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Office", c.getString(0))
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun theMigratedDatabaseOpensWithRoom() {
        helper.createDatabase(DB_NAME, 1).close()
        helper.runMigrationsAndValidate(DB_NAME, 10, true, *AppDatabase.MIGRATIONS).close()
        // Opening the migrated file with the real builder must not trigger Room's identity crash.
        val db = Room.databaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
            DB_NAME,
        ).addMigrations(*AppDatabase.MIGRATIONS).build()
        try {
            assertEquals(0, runBlocking { db.bucketDao().count(0) })
            assertEquals(0, runBlocking { db.seriesBucketDao().count(0) })
            assertEquals(0, runBlocking { db.bluetoothDao().devices().size })
            assertEquals(0, runBlocking { db.alarmDao().observe().first().size })
            assertEquals(0, runBlocking { db.speedTestDao().observeLatest(10).first().size })
            assertEquals(0, runBlocking { db.indicatorOffDao().open().size })
        } finally {
            db.close()
        }
    }

    private companion object {
        const val DB_NAME = "migration-test.db"
    }
}
