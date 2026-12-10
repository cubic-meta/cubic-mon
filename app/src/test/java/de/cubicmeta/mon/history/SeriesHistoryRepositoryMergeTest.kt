package de.cubicmeta.mon.history

import org.junit.Assert.assertEquals
import org.junit.Test

class SeriesHistoryRepositoryMergeTest {
    private fun bucket(series: SeriesId, startMs: Long, value: Long, weight: Long = 1_000) =
        SeriesBucket(series, Tier.SECOND, startMs, value * weight, weight, value, value)

    @Test
    fun `same slot rows blend and series stay apart`() {
        val stored = listOf(bucket(SeriesId.BATTERY_LEVEL, 0, 80), bucket(SeriesId.CPU_FREQ_PERMILLE, 0, 500))
        val unflushed = listOf(bucket(SeriesId.BATTERY_LEVEL, 0, 60), bucket(SeriesId.BATTERY_LEVEL, 1_000, 70))
        val merged = SeriesHistoryRepository.merge(stored, unflushed)
        val battery = merged.getValue(SeriesId.BATTERY_LEVEL)
        assertEquals(listOf(0L, 1_000L), battery.map { it.startMs })
        assertEquals(70, battery[0].avg)
        assertEquals(60, battery[0].min)
        assertEquals(80, battery[0].max)
        assertEquals(500, merged.getValue(SeriesId.CPU_FREQ_PERMILLE).single().avg)
    }

    @Test
    fun `unflushed rows are sorted in among stored ones`() {
        val merged = SeriesHistoryRepository.merge(
            listOf(bucket(SeriesId.SCREEN_ON, 2_000, 1), bucket(SeriesId.SCREEN_ON, 0, 1)),
            listOf(bucket(SeriesId.SCREEN_ON, 1_000, 0)),
        )
        assertEquals(listOf(0L, 1_000L, 2_000L), merged.getValue(SeriesId.SCREEN_ON).map { it.startMs })
    }

    @Test
    fun `nothing yields an empty map`() {
        assertEquals(emptyMap<SeriesId, List<SeriesBucket>>(), SeriesHistoryRepository.merge(emptyList(), emptyList()))
    }
}
