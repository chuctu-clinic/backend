package vn.chuctu.clinic.duty;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Optional;
import vn.chuctu.clinic.common.VnTime;

/** Hai ca trực trong ngày (giờ Việt Nam): sáng 08:00-12:00, chiều 12:00-16:30. */
public enum Shift {
    MORNING("Sáng", "08:00", "12:00"),
    AFTERNOON("Chiều", "12:00", "16:30");

    private final String label;
    private final String start;
    private final String end;

    Shift(String label, String start, String end) {
        this.label = label;
        this.start = start;
        this.end = end;
    }

    public String label() { return label; }
    public String start() { return start; }
    public String end() { return end; }

    /** Ca đang diễn ra tại thời điểm now; ngoài giờ thì rỗng. */
    public static Optional<Shift> at(Instant now) {
        int minutes = VnTime.minutesOfDay(now);
        for (Shift s : values()) {
            if (minutes >= VnTime.hhmmToMinutes(s.start) && minutes < VnTime.hhmmToMinutes(s.end)) {
                return Optional.of(s);
            }
        }
        return Optional.empty();
    }

    /** Ca của ngày date đã kết thúc tại thời điểm now (ngày đã qua, hoặc hôm nay đã quá giờ hết ca). */
    public boolean endedBy(LocalDate date, Instant now) {
        return !now.isBefore(VnTime.slotInstant(date, end));
    }

    /** Đọc tên ca đúng như MORNING/AFTERNOON; không hợp lệ thì rỗng. */
    public static Optional<Shift> parse(String s) {
        if (s == null) return Optional.empty();
        for (Shift shift : values()) {
            if (shift.name().equals(s)) return Optional.of(shift);
        }
        return Optional.empty();
    }

    /** Thứ Hai của tuần chứa ngày d. */
    public static LocalDate weekStart(LocalDate d) {
        return d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }
}
