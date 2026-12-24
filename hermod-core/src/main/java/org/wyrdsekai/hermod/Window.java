package org.wyrdsekai.hermod;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Some hours of some days, in the house's time zone: {@code "sat 18:00-23:00"}, {@code "mon,tue 08:00-12:00"},
 * {@code "daily 22:00-06:00"}, {@code "sun all-day"}. Hours that go past midnight belong to the day they begin on.
 *
 * @param days  the days
 * @param from  when it opens, or null for all day
 * @param until when it closes; earlier than {@code from} means the next day
 */
public record Window(Set<DayOfWeek> days, LocalTime from, LocalTime until) {

    private static final List<String> NAMES = List.of("mon", "tue", "wed", "thu", "fri", "sat", "sun");
    private static final String HOUR = "([01][0-9]|2[0-3]):[0-5][0-9]";

    /** Checks the fields. */
    public Window {
        if (days.isEmpty()) throw new IllegalArgumentException("a window without days");
        days = java.util.Collections.unmodifiableSet(EnumSet.copyOf(days));
        if ((from == null) != (until == null)) throw new IllegalArgumentException("a window needs both hours or none");
        if (from != null && from.equals(until)) throw new IllegalArgumentException("a window that opens when it closes");
    }

    /**
     * Read a window.
     *
     * @param text as {@link #toString} writes it
     * @return the window
     * @throws IllegalArgumentException if it is not one
     */
    public static Window parse(String text) {
        var p = text == null ? new String[0] : text.split(" ");
        if (p.length != 2) throw new IllegalArgumentException("not a window");
        var days = EnumSet.noneOf(DayOfWeek.class);
        if (p[0].equals("daily")) days.addAll(EnumSet.allOf(DayOfWeek.class));
        else for (var d : p[0].split(",", -1)) {
            if (!NAMES.contains(d)) throw new IllegalArgumentException("not a window");
            days.add(DayOfWeek.of(NAMES.indexOf(d) + 1));
        }
        if (p[1].equals("all-day")) return new Window(days, null, null);
        if (!p[1].matches(HOUR + "-" + HOUR)) throw new IllegalArgumentException("not a window");
        return new Window(days, LocalTime.parse(p[1].substring(0, 5)), LocalTime.parse(p[1].substring(6)));
    }

    /**
     * Whether it is open.
     *
     * @param now the time in the house, or null when the house's zone is not known
     * @return true if it is; never when the time is not known
     */
    public boolean isOpen(ZonedDateTime now) {
        if (now == null) return false;
        var day = now.getDayOfWeek();
        var time = now.toLocalTime();
        if (from == null) return days.contains(day);
        if (from.isBefore(until)) return days.contains(day) && !time.isBefore(from) && time.isBefore(until);
        return days.contains(day) && !time.isBefore(from) || days.contains(day.minus(1)) && time.isBefore(until);
    }

    /** Whether it is open and opened before midnight. */
    boolean isOfYesterday(ZonedDateTime now) {
        return now != null && from != null && until.isBefore(from) && now.toLocalTime().isBefore(until) && days.contains(now.getDayOfWeek().minus(1));
    }

    @Override
    public String toString() {
        var d = days.size() == 7 ? "daily" : Arrays.stream(DayOfWeek.values()).filter(days::contains)
            .map(x -> NAMES.get(x.getValue() - 1)).collect(Collectors.joining(",")).toLowerCase(Locale.ROOT);
        return d + " " + (from == null ? "all-day" : from + "-" + until);
    }
}
