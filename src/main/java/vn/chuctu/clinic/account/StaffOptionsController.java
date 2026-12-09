package vn.chuctu.clinic.account;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.chuctu.clinic.common.Errors;
import vn.chuctu.clinic.duty.DutyRosterService;

/** Danh sách bác sĩ, kỹ thuật viên đang hoạt động để lễ tân và bác sĩ chọn người phụ trách bệnh nhân. Mọi nhân viên xem được. */
@RestController
public class StaffOptionsController {

    private static final Set<String> ROLES = Set.of("DOCTOR", "TECHNICIAN");

    private final UserRepository users;
    private final DutyRosterService duty;

    public StaffOptionsController(UserRepository users, DutyRosterService duty) {
        this.users = users;
        this.duty = duty;
    }

    @GetMapping("/api/staff/staff-options")
    Map<String, Object> options(@RequestParam(name = "role", required = false) String role) {
        if (role == null || !ROLES.contains(role)) throw Errors.badRequest("Vai trò không hợp lệ.");
        DutyRosterService.OnDuty onDuty = duty.onDuty(role);
        // Ca hiện tại đã xếp người thì chỉ hiện người trong ca, vẫn sắp theo tên
        List<Map<String, Object>> staff = users.findByRoleAndActiveTrueOrderByFullNameAsc(role).stream()
                .filter(u -> !onDuty.scheduled() || onDuty.userIds().contains(u.getId())).map(u -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", String.valueOf(u.getId()));
            item.put("fullName", u.getFullName());
            return item;
        }).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("staff", staff);
        out.put("scheduled", onDuty.scheduled());
        out.put("shift", onDuty.shift() == null ? null : onDuty.shift().name());
        return out;
    }
}
