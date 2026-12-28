package com.aemtoolkit.core.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class ScheduleSpecTest {

    private static LocalDateTime t(String iso) {
        return LocalDateTime.parse(iso);
    }

    @Test
    void dailyIsDueOnceWithinGraceWindow() {
        ScheduleSpec s = ScheduleSpec.of("daily", "02:30", null, 1);
        assertNull(s.dueOccurrence(t("2026-11-23T02:29:59"), null));              // not yet
        assertEquals(t("2026-11-23T02:30:00"), s.dueOccurrence(t("2026-11-23T02:30:05"), null));
        assertEquals(t("2026-11-23T02:30:00"), s.dueOccurrence(t("2026-11-23T02:44:00"), null)); // late tick still fires
        assertNull(s.dueOccurrence(t("2026-11-23T02:46:00"), null));              // beyond grace -> skipped
        assertNull(s.dueOccurrence(t("2026-11-23T02:31:00"), t("2026-11-23T02:30:00")));          // already triggered
        assertNotNull(s.dueOccurrence(t("2026-11-24T02:30:10"), t("2026-11-23T02:30:00")));       // next day fires again
    }

    @Test
    void windowCanStraddleMidnight() {
        ScheduleSpec s = ScheduleSpec.of("daily", "23:55", null, 1);
        assertEquals(t("2026-11-22T23:55:00"), s.dueOccurrence(t("2026-11-23T00:03:00"), null));
    }

    @Test
    void weeklyOnlyOnChosenDay() {
        ScheduleSpec s = ScheduleSpec.of("weekly", "06:00", "mon", 1);   // 2026-11-23 is a Monday
        assertNotNull(s.dueOccurrence(t("2026-11-23T06:01:00"), null));
        assertNull(s.dueOccurrence(t("2026-11-24T06:01:00"), null));
        assertEquals("Weekly on MON at 06:00 UTC", s.label());
    }

    @Test
    void monthlyOnlyOnChosenDay() {
        ScheduleSpec s = ScheduleSpec.of("monthly", "1:05", null, 15);
        assertNotNull(s.dueOccurrence(t("2026-12-15T01:06:00"), null));
        assertNull(s.dueOccurrence(t("2026-12-16T01:06:00"), null));
        assertEquals("Monthly on day 15 at 01:05 UTC", s.label());
    }

    @Test
    void rejectsBadInput() {
        assertThrows(IllegalArgumentException.class, () -> ScheduleSpec.of("daily", "25:00", null, 1));
        assertThrows(IllegalArgumentException.class, () -> ScheduleSpec.of("daily", null, null, 1));
        assertThrows(IllegalArgumentException.class, () -> ScheduleSpec.of("weekly", "02:00", "FUNDAY", 1));
        assertThrows(IllegalArgumentException.class, () -> ScheduleSpec.of("monthly", "02:00", null, 31));
        assertThrows(IllegalArgumentException.class, () -> ScheduleSpec.of("hourly", "02:00", null, 1));
    }
}
