package de.cubicmeta.mon.ui

import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.SeriesUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class SeriesInfoTest {

    /** A bare status number, a share of time or a dBm figure means nothing without an explanation. */
    @Test
    fun `every series whose value needs reading help has an explanation`() {
        val needsHelp = setOf(SeriesUnit.LEVEL, SeriesUnit.FLAG, SeriesUnit.DBM, SeriesUnit.MBPS)
        SeriesId.entries.filter { it.unit in needsHelp }.forEach { assertNotNull("$it has no info", it.info) }
    }

    @Test
    fun `series that share a chart share one explanation`() {
        assertEquals(SeriesId.WIFI_RSSI_DBM.info, SeriesId.MOBILE_DBM.info)
        val clusters = listOf(SeriesId.CPU_CLUSTER_0_KHZ, SeriesId.CPU_CLUSTER_1_KHZ, SeriesId.CPU_CLUSTER_2_KHZ, SeriesId.CPU_CLUSTER_3_KHZ)
        assertEquals(1, clusters.map { it.info }.distinct().size)
    }
}
