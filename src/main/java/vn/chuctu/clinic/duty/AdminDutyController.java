package vn.chuctu.clinic.duty;

import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Lịch trực: thao tác của quản trị viên. */
@RestController
public class AdminDutyController {

    private final DutyRosterService roster;

    public AdminDutyController(DutyRosterService roster) {
        this.roster = roster;
    }

    /** Chép lịch của tuần trước sang tuần chứa ngày week, chỉ điền các ô còn trống. */
    @PostMapping("/api/admin/duty-roster/copy-week")
    Map<String, Object> copyWeek(@RequestBody(required = false) JsonNode json) {
        return Map.of("copied", roster.copyWeek(DutyForms.parseWeek(json)));
    }
}
