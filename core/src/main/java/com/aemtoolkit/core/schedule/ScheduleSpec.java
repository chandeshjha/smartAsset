package com.aemtoolkit.core.schedule;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A recurring schedule: daily, weekly (day + time) or monthly (day 1-28 + time). All times are UTC.
 * <p>
 * A once-a-minute ticker asks {@link #dueOccurrence} whether a run is due. An occurrence is "due" for up to
 * {@link #GRACE} after its time, and only once (the caller remembers the last triggered occurrence), so a
 * briefly busy or restarting instance still fires the run, but a long outage does not cause a surprise run.
 */
public final class ScheduleSpec {

    public static final Duration GRACE = Duration.ofMinutes(15);
    private static final Pattern TIME = Pattern.compile("^([01]?\\d|2[0-3]):([0-5]\\d)$");

    private final String frequency;
    private final LocalTime time;
    private final DayOfWeek dayOfWeek;
    private final int dayOfMonth;

    private ScheduleSpec(String frequency, LocalTime time, DayOfWeek dayOfWeek, int dayOfMonth) {
        this.frequency = frequency;
        this.time = time;
        this.dayOfWeek = dayOfWeek;
        this.dayOfMonth = dayOfMonth;
    }

    /**
     * @param frequency  daily | weekly | monthly
     * @param time       HH:mm (UTC)
     * @param dayOfWeek  MON..SUN (weekly only)
     * @param dayOfMonth 1..28 (monthly only)
     * @throws IllegalArgumentException with a user-presentable message
     */
    public static ScheduleSpec of(String frequency, String time, String dayOfWeek, int dayOfMonth) {
        Matcher t = TIME.matcher(time == null ? "" : time.trim());
        if (!t.matches()) {
            throw new IllegalArgumentException("Time must be HH:mm");
        }
        LocalTime lt = LocalTime.of(Integer.parseInt(t.group(1)), Integer.parseInt(t.group(2)));
        String f = frequency == null ? "" : frequency.trim().toLowerCase(Locale.ROOT);
        switch (f) {
            case "daily":
                return new ScheduleSpec(f, lt, null, 0);
            case "weekly":
                return new ScheduleSpec(f, lt, parseDay(dayOfWeek), 0);
            case "monthly":
                if (dayOfMonth < 1 || dayOfMonth > 28) {
                    throw new IllegalArgumentException("Day of month must be 1-28");
                }
                return new ScheduleSpec(f, lt, null, dayOfMonth);
            default:
                throw new IllegalArgumentException("Frequency must be daily, weekly or monthly");
        }
    }

    private static DayOfWeek parseDay(String d) {
        String s = d == null ? "" : d.trim().toUpperCase(Locale.ROOT);
        if (s.length() >= 3) {
            for (DayOfWeek candidate : DayOfWeek.values()) {
                if (candidate.name().startsWith(s.substring(0, 3))) {
                    return candidate;
                }
            }
        }
        throw new IllegalArgumentException("Day of week must be MON..SUN");
    }

    private boolean runsOn(LocalDate day) {
        switch (frequency) {
            case "weekly": return day.getDayOfWeek() == dayOfWeek;
            case "monthly": return day.getDayOfMonth() == dayOfMonth;
            default: return true;
        }
    }

    /**
     * @param nowUtc        current UTC time
     * @param lastTriggered the occurrence that was last triggered, or null
     * @return the occurrence that should be triggered now, or null when nothing is due
     */
    public LocalDateTime dueOccurrence(LocalDateTime nowUtc, LocalDateTime lastTriggered) {
        for (int back = 0; back <= 1; back++) {          // today, then yesterday (window may straddle midnight)
            LocalDate day = nowUtc.toLocalDate().minusDays(back);
            if (!runsOn(day)) {
                continue;
            }
            LocalDateTime occurrence = day.atTime(time);
            if (occurrence.isAfter(nowUtc) || occurrence.isBefore(nowUtc.minus(GRACE))) {
                continue;
            }
            if (lastTriggered == null || lastTriggered.isBefore(occurrence)) {
                return occurrence;
            }
        }
        return null;
    }

    public String getFrequency() { return frequency; }
    public String getTime() { return String.format("%02d:%02d", time.getHour(), time.getMinute()); }
    public String getDayOfWeek() { return dayOfWeek == null ? "" : dayOfWeek.name().substring(0, 3); }
    public int getDayOfMonth() { return dayOfMonth; }

    public String label() {
        switch (frequency) {
            case "weekly": return "Weekly on " + getDayOfWeek() + " at " + getTime() + " UTC";
            case "monthly": return "Monthly on day " + dayOfMonth + " at " + getTime() + " UTC";
            default: return "Daily at " + getTime() + " UTC";
        }
    }
}
