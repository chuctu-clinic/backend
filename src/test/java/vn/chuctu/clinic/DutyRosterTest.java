package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.common.VnTime;

/** Xem lịch trực theo tuần và danh sách nhân viên xếp được lịch. */
class DutyRosterTest extends IntegrationTest {

    @BeforeEach
    void dongHo() {
        clock.set(VnTime.slotInstant(LocalDate.of(2026, 12, 15), "09:00"));
    }

    private User named(User user, String fullName) {
        jdbc.update("UPDATE users SET full_name = ? WHERE id = ?", fullName, user.getId());
        return user;
    }

    private void xep(String date, String shift, User user) {
        jdbc.update("INSERT INTO duty_shifts (duty_date, shift, user_id, created_at) VALUES (?, ?, ?, NOW(6))",
                date, shift, user.getId());
    }

    private static List<String> names(JsonNode people) {
        List<String> out = new ArrayList<>();
        for (JsonNode p : people) out.add(p.get("fullName").stringValue());
        return out;
    }

    @Test
    @DisplayName("xem lịch tuần: ngày bắt đầu từ thứ hai, đủ 7 ngày, người đúng ô")
    void xemLichTuan() {
        User doctor = named(createUser("DOCTOR"), "BS An");
        User tech = named(createUser("TECHNICIAN"), "KTV Bình");
        xep("2026-12-15", "MORNING", doctor);
        xep("2026-12-16", "AFTERNOON", tech);
        JsonNode json = loginAs(doctor).get("/api/staff/duty-roster?week=2026-12-17").expectStatus(200).json();
        assertThat(json.get("week").stringValue()).isEqualTo("2026-12-14");
        assertThat(json.get("today").stringValue()).isEqualTo("2026-12-15");
        assertThat(json.get("currentShift").stringValue()).isEqualTo("MORNING");
        JsonNode days = json.get("days");
        assertThat(days.size()).isEqualTo(7);
        assertThat(days.get(0).get("date").stringValue()).isEqualTo("2026-12-14");
        assertThat(days.get(6).get("date").stringValue()).isEqualTo("2026-12-20");
        JsonNode first = days.get(1).get("MORNING").get(0);
        assertThat(first.get("fullName").stringValue()).isEqualTo("BS An");
        assertThat(first.get("role").stringValue()).isEqualTo("DOCTOR");
        assertThat(first.get("id").isString()).isTrue();
        assertThat(days.get(2).get("AFTERNOON").size()).isEqualTo(1);
        int total = 0;
        for (JsonNode day : days) total += day.get("MORNING").size() + day.get("AFTERNOON").size();
        assertThat(total).isEqualTo(2);
    }

    @Test
    @DisplayName("mọi vai trò nội bộ xem được, chưa đăng nhập 401, người dùng website 403")
    void moiVaiTroNoiBoXemDuoc() {
        client().staff().get("/api/staff/duty-roster").expectStatus(200);
        loginAs(createUser("TECHNICIAN")).get("/api/staff/duty-roster").expectStatus(200);
        client().staff("admin@chuctu.vn").get("/api/staff/duty-roster").expectStatus(200);
        client().get("/api/staff/duty-roster").expectStatus(401);
        loginAs(createUser("USER")).get("/api/staff/duty-roster").expectStatus(403);
    }

    @Test
    @DisplayName("không hiện người bị khoá")
    void khongHienNguoiBiKhoa() {
        User doctor = named(createUser("DOCTOR"), "BS An");
        xep("2026-12-15", "MORNING", doctor);
        jdbc.update("UPDATE users SET is_active = 0 WHERE id = ?", doctor.getId());
        JsonNode days = client().staff().get("/api/staff/duty-roster?week=2026-12-15").expectStatus(200).json().get("days");
        assertThat(days.get(1).get("MORNING").size()).isZero();
    }

    @Test
    @DisplayName("tuần qua năm mới")
    void tuanQuaNam() {
        JsonNode json = client().staff().get("/api/staff/duty-roster?week=2026-12-31").expectStatus(200).json();
        assertThat(json.get("week").stringValue()).isEqualTo("2026-12-28");
        assertThat(json.get("days").get(6).get("date").stringValue()).isEqualTo("2027-01-03");
    }

    @Test
    @DisplayName("ngày sai định dạng trả 400")
    void ngaySaiDinhDang() {
        client().staff().get("/api/staff/duty-roster?week=15-12-2026").expectStatus(400);
    }

    @Test
    @DisplayName("ngoài giờ thì không có ca hiện tại")
    void ngoaiGioThiKhongCoCa() {
        clock.set(VnTime.slotInstant(LocalDate.of(2026, 12, 15), "17:00"));
        JsonNode json = client().staff().get("/api/staff/duty-roster").expectStatus(200).json();
        assertThat(json.get("currentShift").isNull()).isTrue();
    }

    @Test
    @DisplayName("danh sách nhân viên xếp được lịch: tiếp tân, bác sĩ, kỹ thuật viên đang hoạt động")
    void danhSachNhanVienXepLich() {
        named(createUser("DOCTOR"), "BS An");
        named(createUser("TECHNICIAN"), "KTV Bình");
        User locked = named(createUser("DOCTOR"), "BS Khoá");
        jdbc.update("UPDATE users SET is_active = 0 WHERE id = ?", locked.getId());
        createUser("USER");
        JsonNode json = client().staff().get("/api/staff/duty-roster/candidates").expectStatus(200).json();
        List<String> roles = new ArrayList<>();
        for (JsonNode p : json.get("staff")) roles.add(p.get("role").stringValue());
        assertThat(roles).doesNotContain("ADMIN", "USER").contains("RECEPTIONIST", "DOCTOR", "TECHNICIAN");
        assertThat(names(json.get("staff"))).contains("BS An", "KTV Bình").doesNotContain("BS Khoá");
        // Thứ tự: bác sĩ, kỹ thuật viên, tiếp tân
        assertThat(roles.indexOf("DOCTOR")).isLessThan(roles.indexOf("TECHNICIAN"));
        assertThat(roles.indexOf("TECHNICIAN")).isLessThan(roles.indexOf("RECEPTIONIST"));
        loginAs(createUser("DOCTOR")).get("/api/staff/duty-roster/candidates").expectStatus(403);
        loginAs(createUser("TECHNICIAN")).get("/api/staff/duty-roster/candidates").expectStatus(403);
        client().staff("admin@chuctu.vn").get("/api/staff/duty-roster/candidates").expectStatus(200);
    }
}
