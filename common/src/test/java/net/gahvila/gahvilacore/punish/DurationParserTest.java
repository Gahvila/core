package net.gahvila.gahvilacore.punish;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class DurationParserTest {

    @Test
    void parsesCommonAndCompoundDurations() {
        assertEquals(DurationParser.PERMANENT, DurationParser.parseMillis("perm"));
        assertEquals(DurationParser.PERMANENT, DurationParser.parseMillis("PERMANENT"));
        assertEquals(30_000L, DurationParser.parseMillis("30s"));
        assertEquals(600_000L, DurationParser.parseMillis("10m"));
        assertEquals(7_200_000L, DurationParser.parseMillis("2h"));
        assertEquals(7L * 86_400_000L, DurationParser.parseMillis("7d"));
        assertEquals(14L * 86_400_000L, DurationParser.parseMillis("2w"));
        assertEquals(30L * 86_400_000L, DurationParser.parseMillis("1mo"));
        assertEquals(365L * 86_400_000L, DurationParser.parseMillis("1y"));
        assertEquals((86_400_000L) + (12L * 3_600_000L) + (30L * 60_000L), DurationParser.parseMillis("1d12h30m"));
        assertNull(DurationParser.parseMillis("hacking"));
        assertNull(DurationParser.parseMillis("0d"));
        assertNull(DurationParser.parseMillis(""));
    }

    @Test
    void formatsFinnishDurationsWithLibertyBansParity() {
        assertEquals("ääretön", DurationParser.formatDuration(-1L, "ääretön"));
        assertEquals("45 sekuntin", DurationParser.formatDuration(45_000L, "ääretön"));
        assertEquals("5 päivän", DurationParser.formatDuration(5L * 86_400_000L, "ääretön"));
        assertEquals("1 viikon", DurationParser.formatDuration(7L * 86_400_000L, "ääretön"));
        assertEquals("1 päivän ja 2 tunnin", DurationParser.formatDuration(86_400_000L + 2L * 3_600_000L, "ääretön"));
        assertEquals("1 viikon, 2 päivän, ja 3 tunnin",
                DurationParser.formatDuration(7L * 86_400_000L + 2L * 86_400_000L + 3L * 3_600_000L, "ääretön"));
    }
}
