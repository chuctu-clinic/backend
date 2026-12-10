package vn.chuctu.clinic.duty;

import java.text.Collator;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.account.UserRepository;
import vn.chuctu.clinic.common.Errors;
import vn.chuctu.clinic.common.VnTime;

/** Xem lịch trực theo tuần và danh sách nhân viên xếp được lịch. */
@Service
public class DutyRosterService {

    /** Vai trò xếp được lịch trực, cũng là thứ tự hiển thị trong một ô. */
    public static final List<String> ROSTER_ROLES = List.of("DOCTOR", "TECHNICIAN", "RECEPTIONIST");

    /** So tên theo thứ tự tiếng Việt ("Đặng" đứng trước "Võ"), không theo mã ký tự. */
    private static final Collator VI = Collator.getInstance(Locale.forLanguageTag("vi"));

    private static final Comparator<User> ORDER = Comparator
            .comparingInt((User u) -> ROSTER_ROLES.indexOf(u.getRole()))
            .thenComparing(User::getFullName, Comparator.nullsLast((String a, String b) -> VI.compare(a, b)));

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
        // Ca của hôm nay đã hết giờ: giao diện ẩn nút sửa, server cũng từ chối sửa
        LocalDate today = VnTime.today(clock.instant());
        out.put("endedShifts", java.util.Arrays.stream(Shift.values()).filter(s -> s.endedBy(today, clock.instant())).map(Shift::name).toList());
        out.put("days", days);
        return out;
    }

    /** Những người của một vai trò đang trực ca hiện tại. shift null khi ngoài giờ; scheduled false khi ca chưa xếp ai (hoặc ngoài giờ). */
    public record OnDuty(boolean scheduled, Shift shift, Set<Long> userIds) {}

    /** Người đang trực ở ca hiện tại (theo Clock) của vai trò role; chỉ tính tài khoản đang hoạt động và đúng vai trò. */
    @Transactional(readOnly = true)
    public OnDuty onDuty(String role) {
        Shift shift = Shift.at(clock.instant()).orElse(null);
        if (shift == null) return new OnDuty(false, null, Set.of());
        LocalDate today = VnTime.today(clock.instant());
        Set<Long> ids = new LinkedHashSet<>();
        Set<Long> inRole = new HashSet<>();
        for (User u : users.findByRoleAndActiveTrueOrderByFullNameAsc(role)) inRole.add(u.getId());
        for (DutyShift d : shifts.findByDutyDateAndShift(today, shift.name())) {
            if (inRole.contains(d.getUserId())) ids.add(d.getUserId());
        }
        return new OnDuty(!ids.isEmpty(), shift, ids);
    }

    /** Mọi tài khoản đang hoạt động xếp lịch được. */
    public List<Map<String, Object>> candidates() {
        return users.findByRoleInAndActiveTrue(ROSTER_ROLES).stream().sorted(ORDER).map(DutyRosterService::person).toList();
    }

    /**
     * Thay toàn bộ người của một ô lịch. Thứ tự kiểm: ngày đã qua, ca đã kết thúc, quyền của tiếp tân (chỉ hôm nay), rồi người xếp được.
     * userIds null là rỗng, id lặp chỉ tính một lần.
     */
    @Transactional
    public Map<String, Object> replaceCell(User actor, LocalDate date, Shift shift, List<Long> userIds) {
        LocalDate today = VnTime.today(clock.instant());
        if (date.isBefore(today)) throw Errors.conflict("Không sửa được lịch trực của ngày đã qua.", "PAST_DATE");
        if (shift.endedBy(date, clock.instant())) throw Errors.conflict("Không sửa được lịch trực của ca đã kết thúc.", "PAST_SHIFT");
        if ("RECEPTIONIST".equals(actor.getRole()) && !date.equals(today)) {
            throw Errors.forbidden("Tiếp tân chỉ sửa được lịch trực của hôm nay.");
        }
        Set<Long> wanted = userIds == null ? Set.of() : new LinkedHashSet<>(userIds);
        Map<Long, User> eligible = new HashMap<>();
        for (User u : users.findByRoleInAndActiveTrue(ROSTER_ROLES)) eligible.put(u.getId(), u);
        for (Long id : wanted) {
            if (!eligible.containsKey(id)) {
                throw Errors.validation(Map.of("userIds", "Có nhân viên không xếp lịch trực được."));
            }
        }
        shifts.deleteByDutyDateAndShift(date, shift.name());
        shifts.flush();
        for (Long id : wanted) shifts.save(row(date, shift, id));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", date.toString());
        out.put("shift", shift.name());
        out.put("staff", wanted.stream().map(eligible::get).sorted(ORDER).map(DutyRosterService::person).toList());
        return out;
    }

    /** Kết quả chép tuần: copied là số ô đã điền, source là số ô của tuần trước có ít nhất một người xếp được. */
    public record CopyResult(int copied, int source) {}

    /** Chép lịch tuần trước sang tuần chứa anyDay: bỏ ngày đã qua, ca đã kết thúc và ô đã có người. */
    @Transactional
    public CopyResult copyWeek(LocalDate anyDay) {
        LocalDate today = VnTime.today(clock.instant());
        LocalDate start = Shift.weekStart(anyDay);
        Set<Long> eligible = new HashSet<>();
        for (User u : users.findByRoleInAndActiveTrue(ROSTER_ROLES)) eligible.add(u.getId());
        // Đếm ô nguồn để giao diện phân biệt "tuần trước chưa có lịch" với "không còn ô trống để chép"
        Set<String> sourceCells = new HashSet<>();
        for (DutyShift d : shifts.findByDutyDateBetween(start.minusDays(7), start.minusDays(1))) {
            if (eligible.contains(d.getUserId())) sourceCells.add(d.getDutyDate() + "|" + d.getShift());
        }
        int filled = 0;
        for (int i = 0; i < 7; i++) {
            LocalDate date = start.plusDays(i);
            if (date.isBefore(today)) continue;
            for (Shift shift : Shift.values()) {
                if (shift.endedBy(date, clock.instant())) continue;
                if (!shifts.findByDutyDateAndShift(date, shift.name()).isEmpty()) continue;
                Set<Long> source = new LinkedHashSet<>();
                for (DutyShift d : shifts.findByDutyDateAndShift(date.minusDays(7), shift.name())) {
                    if (eligible.contains(d.getUserId())) source.add(d.getUserId());
                }
                if (source.isEmpty()) continue;
                for (Long id : source) shifts.save(row(date, shift, id));
                filled++;
            }
        }
        return new CopyResult(filled, sourceCells.size());
    }

    private static DutyShift row(LocalDate date, Shift shift, Long userId) {
        DutyShift d = new DutyShift();
        d.setDutyDate(date);
        d.setShift(shift.name());
        d.setUserId(userId);
        return d;
    }

    private static Map<String, Object> person(User u) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", String.valueOf(u.getId()));
        item.put("fullName", u.getFullName());
        item.put("role", u.getRole());
        return item;
    }
}
