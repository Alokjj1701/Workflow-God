package io.workflowgod.core.model;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * When the organisation works, from app.yaml's {@code working_hours}. With it, a task's {@code due_in}
 * counts working time: {@code 8h} is eight working hours, {@code 2d} two working days, {@code 1w} a
 * working week. Weekends, holidays and nights don't count.
 *
 * @param timeZone the zone the hours are in, such as Asia/Kolkata
 * @param days     working days, such as [Mon, Tue, Wed, Thu, Fri]
 * @param from     opening time, such as "09:00"
 * @param to       closing time, such as "18:00"
 * @param holidays days off, as yyyy-mm-dd
 */
public record WorkingHours(String timeZone, List<String> days, String from, String to, List<String> holidays) {

    public static final List<String> DAY_NAMES = List.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun");

    public WorkingHours {
        days = days == null || days.isEmpty() ? List.of("Mon", "Tue", "Wed", "Thu", "Fri") : List.copyOf(days);
        holidays = holidays == null ? List.of() : List.copyOf(holidays);
        from = from == null ? "09:00" : from;
        to = to == null ? "17:00" : to;
    }

    /** A plain reason the settings can't be used, or null when they can. */
    public String problem() {
        try {
            ZoneId.of(timeZone);
        } catch (RuntimeException e) {
            return "'" + timeZone + "' isn't a time zone. Use a name like Asia/Kolkata or Europe/London";
        }
        for (String d : days) {
            if (!DAY_NAMES.contains(d)) {
                return "'" + d + "' isn't a day. Use Mon, Tue, Wed, Thu, Fri, Sat or Sun";
            }
        }
        LocalTime a;
        LocalTime b;
        try {
            a = LocalTime.parse(from);
            b = LocalTime.parse(to);
        } catch (RuntimeException e) {
            return "Write times as HH:MM, like 09:00";
        }
        if (!a.isBefore(b)) {
            return "The day must end after it starts";
        }
        for (String h : holidays) {
            try {
                LocalDate.parse(h);
            } catch (RuntimeException e) {
                return "Write holidays as yyyy-mm-dd, like 2027-01-26";
            }
        }
        return null;
    }

    public ZoneId zone() {
        return ZoneId.of(timeZone);
    }

    public Duration dayLength() {
        return Duration.between(LocalTime.parse(from), LocalTime.parse(to));
    }

    private Set<DayOfWeek> workingDays() {
        return days.stream().map(d -> DayOfWeek.values()[DAY_NAMES.indexOf(d)]).collect(Collectors.toSet());
    }

    public boolean isWorkingDay(LocalDate d) {
        return workingDays().contains(d.getDayOfWeek()) && !holidays.contains(d.toString());
    }

    /** The moment {@code work} of working time after {@code start}. */
    public Instant add(Instant start, Duration work) {
        ZoneId z = zone();
        LocalTime open = LocalTime.parse(from);
        LocalTime close = LocalTime.parse(to);
        ZonedDateTime t = start.atZone(z);
        long left = work.toSeconds();
        for (int guard = 0; guard < 3700; guard++) {
            LocalDate day = t.toLocalDate();
            if (!isWorkingDay(day) || !t.toLocalTime().isBefore(close)) {
                t = day.plusDays(1).atTime(open).atZone(z);
                continue;
            }
            if (t.toLocalTime().isBefore(open)) {
                t = day.atTime(open).atZone(z);
            }
            long today = Duration.between(t, day.atTime(close).atZone(z)).toSeconds();
            if (left <= today) {
                return t.plusSeconds(left).toInstant();
            }
            left -= today;
            t = day.plusDays(1).atTime(open).atZone(z);
        }
        throw new IllegalStateException("No working time found in ten years; check working_hours");
    }

    /** In words, for people: Mon to Fri, 09:00 to 18:00 (Asia/Kolkata). */
    public String words() {
        return String.join(", ", days) + ", " + from + " to " + to + " (" + timeZone + ")" + (holidays.isEmpty() ? "" : ", " + holidays.size() + " holidays");
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
