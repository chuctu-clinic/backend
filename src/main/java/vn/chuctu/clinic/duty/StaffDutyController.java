package vn.chuctu.clinic.duty;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.chuctu.clinic.common.Errors;
import tools.jackson.databind.JsonNode;
import vn.chuctu.clinic.common.VnTime;
import vn.chuctu.clinic.security.CurrentUser;

/** Lịch trực: mọi nhân viên xem được; danh sách người xếp lịch dành cho tiếp tân và quản trị viên. */
@RestController
public class StaffDutyController {

    private final DutyRosterService roster;
    private final Clock clock;
    private final CurrentUser currentUser;

    public StaffDutyController(DutyRosterService roster, Clock clock, CurrentUser currentUser) {
        this.currentUser = currentUser;
        this.roster = roster;
        this.clock = clock;
    }

    @GetMapping("/api/staff/duty-roster")
    Map<String, Object> week(@RequestParam(name = "week", required = false) String week) {
        LocalDate day = week == null || week.isBlank() ? VnTime.today(clock.instant()) : parseDate(week);
        return roster.week(day);
    }

    static LocalDate parseDate(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw Errors.badRequest("Ngày không hợp lệ.");
        }
    }

    /** Lưu lại người trực của một ô; tiếp tân chỉ sửa được hôm nay (kiểm trong service). */
    @PutMapping("/api/staff/duty-roster/{date}/{shift}")
    Map<String, Object> replaceCell(@PathVariable String date, @PathVariable String shift,
            @RequestBody(required = false) JsonNode json) {
        Shift s = Shift.parse(shift).orElseThrow(() -> Errors.badRequest("Ca trực không hợp lệ."));
        LocalDate day = parseDate(date);
        return roster.replaceCell(currentUser.require(), day, s, DutyForms.parseCell(json).userIds());
    }

    @GetMapping("/api/staff/duty-roster/candidates")
    Map<String, Object> candidates() {
        return Map.of("staff", roster.candidates());
    }
}
