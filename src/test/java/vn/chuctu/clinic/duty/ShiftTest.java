package vn.chuctu.clinic.duty;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vn.chuctu.clinic.common.VnTime;

class ShiftTest {

    private static Optional<Shift> at(String hhmm) {
        return Shift.at(VnTime.slotInstant(LocalDate.of(2026, 12, 15), hhmm));
    }

    @Test
    @DisplayName("ranh giới ca: 08:00 đến trước 12:00 là sáng, 12:00 đến trước 16:30 là chiều")
    void ranhGioiCa() {
        assertEquals(Optional.empty(), at("07:59"));
        assertEquals(Optional.of(Shift.MORNING), at("08:00"));
        assertEquals(Optional.of(Shift.MORNING), at("11:59"));
        assertEquals(Optional.of(Shift.AFTERNOON), at("12:00"));
        assertEquals(Optional.of(Shift.AFTERNOON), at("16:29"));
        assertEquals(Optional.empty(), at("16:30"));
    }

    @Test
    @DisplayName("đầu tuần là thứ Hai của tuần chứa ngày đó")
    void dauTuan() {
        assertEquals(LocalDate.of(2026, 12, 14), Shift.weekStart(LocalDate.of(2026, 12, 15)));
        assertEquals(LocalDate.of(2026, 12, 14), Shift.weekStart(LocalDate.of(2026, 12, 14)));
        assertEquals(LocalDate.of(2026, 12, 14), Shift.weekStart(LocalDate.of(2026, 12, 20)));
        assertEquals(LocalDate.of(2026, 12, 28), Shift.weekStart(LocalDate.of(2027, 1, 1)));
    }

    @Test
    @DisplayName("đọc ca chỉ nhận đúng tên MORNING/AFTERNOON")
    void docCa() {
        assertTrue(Shift.parse("MORNING").isPresent());
        assertEquals(Optional.empty(), Shift.parse("morning"));
        assertEquals(Optional.empty(), Shift.parse(null));
        assertEquals(Optional.empty(), Shift.parse("NIGHT"));
    }
}
