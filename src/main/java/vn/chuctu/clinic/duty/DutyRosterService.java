package vn.chuctu.clinic.duty;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.account.UserRepository;
import vn.chuctu.clinic.common.VnTime;

/** Xem lịch trực theo tuần và danh sách nhân viên xếp được lịch. */
@Service
public class DutyRosterService {

    /** Vai trò xếp được lịch trực, cũng là thứ tự hiển thị trong một ô. */
    public static final List<String> ROSTER_ROLES = List.of("DOCTOR", "TECHNICIAN", "RECEPTIONIST");

    private static final Comparator<User> ORDER = Comparator
            .comparingInt((User u) -> ROSTER_ROLES.indexOf(u.getRole()))
            .thenComparing(User::getFullName, Comparator.nullsLast(Comparator.naturalOrder()));

    private final DutyShiftRepository shifts;
    private final UserRepository users;
    private final Clock clock;

    public DutyRosterService(DutyShiftRepository shifts, UserRepository users, Clock clock) {
        this.shifts = shifts;
        this.users = users;
        this.clock = clock;
    }

    /** Lịch cả tuần (thứ hai đến chủ nhật) chứa anyDay. */
    public Map<String, Object> week(LocalDate anyDay) {
        LocalDate start = Shift.weekStart(anyDay);
        LocalDate end = start.plusDays(6);
        // Chỉ người đang hoạt động và còn đúng vai trò mới hiện, dù dòng lịch cũ vẫn còn
        Map<Long, User> eligible = new HashMap<>();
        for (User u : users.findByRoleInAndActiveTrue(ROSTER_ROLES)) eligible.put(u.getId(), u);
        Map<String, List<User>> cells = new HashMap<>();
        for (DutyShift d : shifts.findByDutyDateBetween(start, end)) {
            User u = eligible.get(d.getUserId());
            if (u == null) continue;
            cells.computeIfAbsent(d.getDutyDate() + "|" + d.getShift(), k -> new ArrayList<>()).add(u);
        }
        List<Map<String, Object>> days = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            LocalDate date = start.plusDays(i);
            Map<String, Object> day = new LinkedHashMap<>();
            day.put("date", date.toString());
            for (Shift s : Shift.values()) {
                List<User> people = cells.getOrDefault(date + "|" + s.name(), List.of());
                day.put(s.name(), people.stream().sorted(ORDER).map(DutyRosterService::person).toList());
            }
            days.add(day);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("week", start.toString());
        out.put("today", VnTime.today(clock.instant()).toString());
        out.put("currentShift", Shift.at(clock.instant()).map(Shift::name).orElse(null));
        out.put("days", days);
        return out;
    }

    /** Mọi tài khoản đang hoạt động xếp lịch được. */
    public List<Map<String, Object>> candidates() {
        return users.findByRoleInAndActiveTrue(ROSTER_ROLES).stream().sorted(ORDER).map(DutyRosterService::person).toList();
    }

    private static Map<String, Object> person(User u) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", String.valueOf(u.getId()));
        item.put("fullName", u.getFullName());
        item.put("role", u.getRole());
        return item;
    }
}
