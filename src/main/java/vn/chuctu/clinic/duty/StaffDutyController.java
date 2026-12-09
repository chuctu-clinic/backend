package vn.chuctu.clinic.duty;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.chuctu.clinic.common.Errors;
import vn.chuctu.clinic.common.VnTime;

/** Lịch trực: mọi nhân viên xem được; danh sách người xếp lịch dành cho tiếp tân và quản trị viên. */
@RestController
public class StaffDutyController {

    private final DutyRosterService roster;
    private final Clock clock;

    public StaffDutyController(DutyRosterService roster, Clock clock) {
        this.roster = roster;
        this.clock = clock;
    }

    @GetMapping("/api/staff/duty-roster")
    Map<String, Object> week(@RequestParam(name = "week", required = false) String week) {
        LocalDate day;
        if (week == null || week.isBlank()) {
            day = VnTime.today(clock.instant());
        } else {
            try {
                day = LocalDate.parse(week);
            } catch (DateTimeParseException e) {
                throw Errors.badRequest("Ngày không hợp lệ.");
            }
        }
        return roster.week(day);
    }

    @GetMapping("/api/staff/duty-roster/candidates")
    Map<String, Object> candidates() {
        return Map.of("staff", roster.candidates());
    }
}
