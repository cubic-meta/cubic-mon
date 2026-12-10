package de.cubicmeta.mon.history

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.cubicmeta.mon.history.db.AppDatabase
import de.cubicmeta.mon.history.db.BucketEntity
import de.cubicmeta.mon.history.db.GaugeBucketEntity
import de.cubicmeta.mon.history.db.SeriesBucketEntity
import de.cubicmeta.mon.history.db.SpeedTestEntity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
// Pinned like AppDatabaseMigrationTest, for the android-all image the JDK 17 toolchain can load.
@Config(sdk = [34])
class HistoryBackupTest {
    private lateinit var source: AppDatabase
    private lateinit var target: AppDatabase
    private var flushes = 0

    @Before
    fun setUp() {
        source = newDb()
        target = newDb()
    }

    @After
    fun tearDown() {
        source.close()
        target.close()
    }

    private fun newDb() = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .build()

    private fun backupOf(db: AppDatabase) = HistoryBackup(db, flushAll = { flushes++ }, appVersion = "test", clock = { 42L })

    private fun fill(db: AppDatabase, offset: Long) = runBlocking {
        db.bucketDao().upsertAdd(
            listOf(
                BucketEntity(Tier.SECOND.id, 1_000 + offset, 1, 2, 3, 4, 5, 6),
                BucketEntity(Tier.DAY.id, 0 + offset, 10, 20, 30, 40, 50, 60),
            ),
        )
        db.gaugeBucketDao().upsertAdd(
            listOf(
                GaugeBucketEntity(Tier.MINUTE.id, 60_000 + offset, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17),
                GaugeBucketEntity(Tier.HOUR.id, 0 + offset, 1, 1, 1),
            ),
        )
        db.seriesBucketDao().upsertAdd(
            listOf(
                SeriesBucketEntity(SeriesId.BATTERY_LEVEL.id, Tier.TEN_SECONDS.id, 10_000 + offset, 500, 10, -5, 90),
                SeriesBucketEntity(SeriesId.LATENCY_MS.id, Tier.DAY.id, 0 + offset, 1, 2, 3, 4),
            ),
        )
        db.speedTestDao().insert(
            SpeedTestEntity(5_000 + offset, 1, "Frankfurt, Germany \"A\"", 2, 15_000, null, 120_000_000, null, 30_000_000, 0),
        )
        db.speedTestDao().insert(
            SpeedTestEntity(6_000 + offset, 4, "wilhelm.tel, Norderstedt", 1, 9_000, 400, 80_000_000, 20_000_000, 100, 50, "Café \"Zum Netz\""),
        )
    }

    /** Every row of every table as sorted strings, for comparing two databases. */
    private fun dump(db: AppDatabase): Map<String, List<String>> = HistoryBackup.TABLES.associateWith { table ->
        db.openHelper.readableDatabase.query("SELECT * FROM $table").use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(c.columnNames.indices.joinToString(",") { "${c.columnNames[it]}=${if (c.isNull(it)) "null" else c.getString(it)}" })
                }
            }.sorted()
        }
    }

    private fun export(db: AppDatabase): String = runBlocking {
        val out = ByteArrayOutputStream()
        backupOf(db).export(out)
        out.toString(Charsets.UTF_8.name())
    }

    private fun import(db: AppDatabase, json: String): HistoryBackup.Counts = runBlocking {
        backupOf(db).import(json.byteInputStream())
    }

    private fun assertRejected(json: String) {
        fill(target, offset = 7)
        val before = dump(target)
        try {
            import(target, json)
            fail("import should have thrown")
        } catch (_: Exception) {
        }
        assertEquals(before, dump(target))
    }

    @Test
    fun roundTripReplacesTheTargetHistory() {
        fill(source, offset = 0)
        fill(target, offset = 999_999)
        val counts = import(target, export(source))
        assertEquals(HistoryBackup.Counts(2, 2, 2, 2), counts)
        assertEquals(dump(source), dump(target))
    }

    @Test
    fun importingTwiceDoesNotDoubleAnything() {
        fill(source, offset = 0)
        val json = export(source)
        import(target, json)
        import(target, json)
        assertEquals(dump(source), dump(target))
    }

    @Test
    fun exportFlushesFirstAndWritesTheHeader() {
        val json = JSONObject(export(source))
        assertEquals(1, flushes)
        assertEquals(HistoryBackup.FORMAT, json.getString("format"))
        assertEquals(HistoryBackup.FORMAT_VERSION, json.getInt("formatVersion"))
        // The live schema, so the test does not break with every migration.
        assertEquals(source.openHelper.readableDatabase.version, json.getInt("schemaVersion"))
        assertEquals(42L, json.getLong("exportedAtMs"))
        assertEquals(0, json.getJSONObject("tables").getJSONObject("bucket").getJSONArray("rows").length())
    }

    @Test
    fun missingDefaultColumnsBecomeZeroAndUnknownColumnsAreIgnored() {
        val json = """
            {"format":"cubic-mon-history","formatVersion":1,"tables":{
              "gauge_bucket":{"columns":["tier","start_ms","mem_weighted_kb_ms","mem_weight_ms","mem_peak_kb","from_the_future"],
                              "rows":[[2,60000,7,8,9,123]]}}}
        """.trimIndent()
        assertEquals(HistoryBackup.Counts(0, 1, 0), import(target, json))
        assertEquals(
            listOf(
                "tier=2,start_ms=60000,mem_weighted_kb_ms=7,mem_weight_ms=8,mem_peak_kb=9,split_weight_ms=0,total_kb_ms=0," +
                    "free_kb_ms=0,cache_kb_ms=0,mapped_kb_ms=0,anon_kb_ms=0,kernel_kb_ms=0,android_peak_kb=0",
            ),
            dump(target)["gauge_bucket"],
        )
    }

    @Test
    fun unknownSeriesAreKeptAndUnknownTiersSkipped() {
        val json = """
            {"format":"cubic-mon-history","formatVersion":1,"tables":{
              "series_bucket":{"columns":["series_id","tier","start_ms","weighted_value_ms","weight_ms","min_value","max_value"],
                               "rows":[[999,1,10000,1,1,1,1],[1,77,10000,1,1,1,1]]}}}
        """.trimIndent()
        assertEquals(HistoryBackup.Counts(0, 0, 1), import(target, json))
        assertTrue(dump(target).getValue("series_bucket").single().startsWith("series_id=999,"))
    }

    @Test
    fun speedTestRowsKeepTheirTextAndNulls() {
        val json = """
            {"format":"cubic-mon-history","formatVersion":1,"tables":{
              "speed_test":{"columns":["time_ms","provider","server","transport","ping_us","jitter_us","down_bps","up_bps","down_bytes","up_bytes"],
                            "rows":[[7,3,"my.server",1,null,null,1000,null,10,0]]}}}
        """.trimIndent()
        assertEquals(HistoryBackup.Counts(0, 0, 0, 1), import(target, json))
        assertEquals(
            // A file from before the network name existed: the column is simply empty.
            listOf("time_ms=7,provider=3,server=my.server,transport=1,ping_us=null,jitter_us=null,down_bps=1000,up_bps=null,down_bytes=10,up_bytes=0,network_name=null"),
            dump(target)["speed_test"],
        )
    }

    @Test
    fun theNetworkNameOfASpeedTestIsImported() {
        val json = """
            {"format":"cubic-mon-history","formatVersion":1,"tables":{
              "speed_test":{"columns":["time_ms","provider","server","transport","down_bytes","up_bytes","network_name"],
                            "rows":[[7,1,"s",1,10,0,"Office"],[8,1,"s",2,10,0,null]]}}}
        """.trimIndent()
        assertEquals(HistoryBackup.Counts(0, 0, 0, 2), import(target, json))
        assertEquals(listOf("Office", null), dump(target).getValue("speed_test").map { row -> row.substringAfter("network_name=").takeIf { it != "null" } })
    }

    @Test
    fun aStringInANumberColumnIsRejected() = assertRejected(
        """{"format":"cubic-mon-history","formatVersion":1,"tables":{"bucket":{"columns":["tier","start_ms","rx_mobile","tx_mobile","rx_other","tx_other","peak_rx_bps","peak_tx_bps"],"rows":[[0,"x",1,1,1,1,1,1]]}}}""",
    )

    @Test
    fun aNullInARequiredColumnIsRejected() = assertRejected(
        """{"format":"cubic-mon-history","formatVersion":1,"tables":{"speed_test":{"columns":["time_ms","provider","server","transport","down_bytes","up_bytes"],"rows":[[1,1,null,1,0,0]]}}}""",
    )

    @Test
    fun wrongFormatIsRejected() = assertRejected("""{"format":"something-else","formatVersion":1,"tables":{}}""")

    @Test
    fun newerFormatIsRejected() = assertRejected("""{"format":"cubic-mon-history","formatVersion":2,"tables":{}}""")

    @Test
    fun missingRequiredColumnIsRejected() = assertRejected(
        """{"format":"cubic-mon-history","formatVersion":1,"tables":{"bucket":{"columns":["tier","start_ms"],"rows":[]}}}""",
    )

    @Test
    fun truncatedFileLeavesTheHistoryAlone() {
        fill(source, offset = 0)
        val json = export(source)
        assertRejected(json.substring(0, json.length / 2))
    }
}
