package ir.se1.monitor.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.TimeZone

class MetricsFormatTest {
    private val utc = TimeZone.getTimeZone("UTC")

    @Test
    fun uptimeFormatting() {
        assertEquals("12d 08h", MetricsFormat.formatUptime(12L * 86_400 + 8L * 3_600 + 59))
        assertEquals("3h 04m", MetricsFormat.formatUptime(3L * 3_600 + 4L * 60 + 5))
        assertEquals("7m", MetricsFormat.formatUptime(7L * 60 + 3))
        assertEquals("0m", MetricsFormat.formatUptime(-5))
    }

    @Test
    fun percentAndSpeedFormatting() {
        assertEquals("24%", MetricsFormat.formatPercent(24.4))
        assertEquals("68%", MetricsFormat.formatPercent(68.0))
        assertEquals("100%", MetricsFormat.formatPercent(150.0))
        assertEquals("0%", MetricsFormat.formatPercent(-1.0))
        assertEquals("120K", MetricsFormat.formatSpeed(123_000))
        assertEquals("1.2M", MetricsFormat.formatSpeed(1_258_291))
        assertEquals("850B", MetricsFormat.formatSpeed(850))
        assertEquals("\u2191120K \u2193850K", MetricsFormat.formatSpeedPair(123_000, 870_400))
    }

    @Test
    fun memoryFormatting() {
        assertEquals("1320 / 2048 MB", MetricsFormat.formatMemory(1320, 2048))
    }

    @Test
    fun syncClockFormatting() {
        // 2026-12-19T00:00:00Z
        val base = 1_797_638_400_000L
        assertEquals("NEVER", MetricsFormat.formatSyncClock(0, base, utc))
        assertEquals("00:00:00", MetricsFormat.formatSyncClock(base, base + 10_000, utc))
        assertEquals("17/12 23:30", MetricsFormat.formatSyncClock(base - 86_400_000L - 1_800_000L, base, utc))
    }

    @Test
    fun timestampFormatting() {
        val base = 1_797_638_400_000L
        assertEquals("Never", MetricsFormat.formatTimestamp(0, utc))
        assertEquals("2026-12-19 00:00:00", MetricsFormat.formatTimestamp(base, utc))
        assertEquals("2026-12-19T00:00:00Z", MetricsFormat.formatIsoTimestamp(base))
    }

    @Test
    fun endpointValidationRequiresHttps() {
        assertNull(MetricsFormat.validateEndpoint("https://se1.example.com/api/v1/metrics"))
        assertNotNull(MetricsFormat.validateEndpoint(""))
        assertNotNull(MetricsFormat.validateEndpoint("http://se1.example.com/api/v1/metrics"))
        assertNotNull(MetricsFormat.validateEndpoint("https:///missing-host"))
        assertNotNull(MetricsFormat.validateEndpoint("not a url"))
    }
}
