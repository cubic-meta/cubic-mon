package de.cubicmeta.mon.speedtest

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException

/** Robolectric for the platform's org.json. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class LibreSpeedServerListTest {
    @Test
    fun parsesHttpsServersAndDropsCleartextOnes() {
        val json = """
            [{"name":"Zurich (b)","server":"//zrh.example/","dlURL":"backend/garbage.php","ulURL":"backend/empty.php","pingURL":"backend/empty.php"},
             {"name":"Amsterdam (a)","server":"https:\/\/ams.example\/backend","dlURL":"garbage.php","ulURL":"empty.php","pingURL":"empty.php"},
             {"name":"Plain","server":"http://plain.example","dlURL":"garbage.php"},
             {"name":"Broken"}]
        """.trimIndent()
        val servers = UrlConnectionHttp.parseLibreSpeedServers(json)
        assertEquals(listOf("Amsterdam (a)", "Zurich (b)"), servers.map { it.name })
        assertEquals("https://zrh.example/backend/garbage.php?ckSize=25", servers[1].toTarget().downloadUrl)
        assertEquals("https://ams.example/backend/empty.php", servers[0].toTarget().pingUrl)
    }

    @Test(expected = IOException::class)
    fun garbageIsAnIOException() {
        UrlConnectionHttp.parseLibreSpeedServers("<html>")
    }

    @Test
    fun `a server list above the limit is refused`() {
        val small = UrlConnectionHttp.readLimited(java.io.ByteArrayInputStream(ByteArray(100)), 100)
        assertEquals(100, small.size)
        val thrown = runCatching { UrlConnectionHttp.readLimited(java.io.ByteArrayInputStream(ByteArray(101)), 100) }.exceptionOrNull()
        assertTrue(thrown is IOException)
    }
}
