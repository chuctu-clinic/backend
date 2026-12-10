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
    @DisplayName("tên trong cùng vai trò sắp theo thứ tự tiếng Việt")
    void tenSapTheoTiengViet() {
        User vo = named(createUser("DOCTOR"), "Võ Văn Bảy");
        User dang = named(createUser("DOCTOR"), "Đặng Thị Hoa");
        User an = named(createUser("DOCTOR"), "An Văn Một");
        xep("2026-12-16", "MORNING", vo);
        xep("2026-12-16", "MORNING", dang);
        xep("2026-12-16", "MORNING", an);
        JsonNode days = client().staff().get("/api/staff/duty-roster?week=2026-12-16").expectStatus(200).json().get("days");
        // Theo mã ký tự "Đ" (U+0110) đứng sau "V"; theo tiếng Việt Đ đứng ngay sau D
        assertThat(names(days.get(2).get("MORNING"))).containsExactly("An Văn Một", "Đặng Thị Hoa", "Võ Văn Bảy");
        List<String> doctors = new ArrayList<>();
        for (JsonNode p : client().staff().get("/api/staff/duty-roster/candidates").expectStatus(200).json().get("staff")) {
            if ("DOCTOR".equals(p.get("role").stringValue())) doctors.add(p.get("fullName").stringValue());
        }
        assertThat(doctors.indexOf("Đặng Thị Hoa")).isLessThan(doctors.indexOf("Võ Văn Bảy"));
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

    // ---------- Sửa ô lịch và chép tuần trước ----------

    private static Object ids(User... users) {
        List<String> out = new ArrayList<>();
        for (User u : users) out.add(String.valueOf(u.getId()));
        return java.util.Map.of("userIds", out);
    }

    private int soDong(String date, String shift) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM duty_shifts WHERE duty_date = ? AND shift = ?", Integer.class, date, shift);
    }

    @Test
    @DisplayName("admin lưu ô: thay chứ không cộng dồn, người sắp bác sĩ, kỹ thuật viên, tiếp tân")
    void adminLuuO() {
        User bs = named(createUser("DOCTOR"), "BS An");
        User ktv = named(createUser("TECHNICIAN"), "KTV Bình");
        User tt = named(createUser("RECEPTIONIST"), "TT Cúc");
        var admin = client().staff("admin@chuctu.vn");
        JsonNode json = admin.put("/api/staff/duty-roster/2026-12-16/MORNING", ids(tt, ktv, bs)).expectStatus(200).json();
        assertThat(json.get("date").stringValue()).isEqualTo("2026-12-16");
        assertThat(json.get("shift").stringValue()).isEqualTo("MORNING");
        assertThat(names(json.get("staff"))).containsExactly("BS An", "KTV Bình", "TT Cúc");
        JsonNode days = admin.get("/api/staff/duty-roster?week=2026-12-16").expectStatus(200).json().get("days");
        assertThat(names(days.get(2).get("MORNING"))).containsExactly("BS An", "KTV Bình", "TT Cúc");
        json = admin.put("/api/staff/duty-roster/2026-12-16/MORNING", ids(bs)).expectStatus(200).json();
        assertThat(names(json.get("staff"))).containsExactly("BS An");
        assertThat(soDong("2026-12-16", "MORNING")).isEqualTo(1);
    }

    @Test
    @DisplayName("tiếp tân chỉ sửa được lịch trực của hôm nay")
    void tiepTanChiSuaHomNay() {
        User bs = createUser("DOCTOR");
        var tiepTan = client().staff();
        tiepTan.put("/api/staff/duty-roster/2026-12-15/AFTERNOON", ids(bs)).expectStatus(200);
        var res = tiepTan.put("/api/staff/duty-roster/2026-12-16/MORNING", ids(bs)).expectStatus(403).json();
        assertThat(res.get("error").get("message").stringValue()).isEqualTo("Tiếp tân chỉ sửa được lịch trực của hôm nay.");
    }

    @Test
    @DisplayName("không sửa lịch trực của ngày đã qua")
    void khongSuaNgayDaQua() {
        JsonNode res = client().staff("admin@chuctu.vn").put("/api/staff/duty-roster/2026-12-14/MORNING", ids(createUser("DOCTOR")))
                .expectStatus(409).json();
        assertThat(res.get("error").get("code").stringValue()).isEqualTo("PAST_DATE");
        assertThat(res.get("error").get("message").stringValue()).isEqualTo("Không sửa được lịch trực của ngày đã qua.");
    }

    @Test
    @DisplayName("ca sáng hôm nay đã kết thúc thì không ai sửa được, ca chiều vẫn sửa được")
    void khongSuaCaDaKetThuc() {
        clock.set(VnTime.slotInstant(LocalDate.of(2026, 12, 15), "12:30"));
        User bs = createUser("DOCTOR");
        for (var nguoi : List.of(client().staff(), client().staff("admin@chuctu.vn"))) {
            JsonNode res = nguoi.put("/api/staff/duty-roster/2026-12-15/MORNING", ids(bs)).expectStatus(409).json();
            assertThat(res.get("error").get("code").stringValue()).isEqualTo("PAST_SHIFT");
            assertThat(res.get("error").get("message").stringValue()).isEqualTo("Không sửa được lịch trực của ca đã kết thúc.");
            nguoi.put("/api/staff/duty-roster/2026-12-15/AFTERNOON", ids(bs)).expectStatus(200);
        }
        assertThat(soDong("2026-12-15", "MORNING")).isZero();
        JsonNode week = client().staff().get("/api/staff/duty-roster").expectStatus(200).json();
        assertThat(week.get("endedShifts").size()).isEqualTo(1);
        assertThat(week.get("endedShifts").get(0).stringValue()).isEqualTo("MORNING");
        // Đúng 16:30 thì ca chiều cũng đã kết thúc
        clock.set(VnTime.slotInstant(LocalDate.of(2026, 12, 15), "16:30"));
        client().staff().put("/api/staff/duty-roster/2026-12-15/AFTERNOON", ids(bs)).expectStatus(409);
        assertThat(client().staff().get("/api/staff/duty-roster").expectStatus(200).json().get("endedShifts").size()).isEqualTo(2);
    }

    @Test
    @DisplayName("lúc 9:00 chưa ca nào kết thúc")
    void chuaCaNaoKetThuc() {
        assertThat(client().staff().get("/api/staff/duty-roster").expectStatus(200).json().get("endedShifts").size()).isZero();
    }

    @Test
    @DisplayName("chép tuần trước bỏ qua ca đã kết thúc của hôm nay")
    void chepBoQuaCaDaKetThuc() {
        clock.set(VnTime.slotInstant(LocalDate.of(2026, 12, 23), "13:00"));
        User bs = createUser("DOCTOR");
        xep("2026-12-16", "MORNING", bs);
        xep("2026-12-16", "AFTERNOON", bs);
        JsonNode res = client().staff("admin@chuctu.vn").post("/api/admin/duty-roster/copy-week", java.util.Map.of("week", "2026-12-21"))
                .expectStatus(200).json();
        assertThat(res.get("copied").intValue()).isEqualTo(1);
        assertThat(soDong("2026-12-23", "MORNING")).isZero();
        assertThat(soDong("2026-12-23", "AFTERNOON")).isEqualTo(1);
    }

    @Test
    @DisplayName("bác sĩ và kỹ thuật viên không sửa được lịch")
    void bacSiKtvKhongSuaDuoc() {
        User bs = createUser("DOCTOR");
        loginAs(createUser("DOCTOR")).put("/api/staff/duty-roster/2026-12-16/MORNING", ids(bs)).expectStatus(403);
        loginAs(createUser("TECHNICIAN")).put("/api/staff/duty-roster/2026-12-16/MORNING", ids(bs)).expectStatus(403);
    }

    @Test
    @DisplayName("người không hợp lệ thì báo lỗi userIds và ô không đổi")
    void nguoiKhongHopLe() {
        User bs = createUser("DOCTOR");
        User khoa = createUser("DOCTOR");
        jdbc.update("UPDATE users SET is_active = 0 WHERE id = ?", khoa.getId());
        Long adminId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'admin@chuctu.vn'", Long.class);
        User user = createUser("USER");
        var admin = client().staff("admin@chuctu.vn");
        admin.put("/api/staff/duty-roster/2026-12-16/MORNING", ids(bs)).expectStatus(200);
        List<Object> xau = List.of(
                List.of(String.valueOf(bs.getId()), String.valueOf(khoa.getId())),
                List.of(String.valueOf(adminId)),
                List.of(String.valueOf(user.getId())),
                List.of("999999"),
                List.of("abc"));
        for (Object list : xau) {
            JsonNode res = admin.put("/api/staff/duty-roster/2026-12-16/MORNING", java.util.Map.of("userIds", list)).expectStatus(400).json();
            assertThat(res.get("error").get("fields").get("userIds").stringValue()).isEqualTo("Có nhân viên không xếp lịch trực được.");
        }
        assertThat(soDong("2026-12-16", "MORNING")).isEqualTo(1);
    }

    @Test
    @DisplayName("id lặp chỉ lưu một dòng, body rỗng làm trống ô")
    void idLapVaRong() {
        User bs = createUser("DOCTOR");
        var admin = client().staff("admin@chuctu.vn");
        admin.put("/api/staff/duty-roster/2026-12-16/MORNING", ids(bs, bs)).expectStatus(200);
        assertThat(soDong("2026-12-16", "MORNING")).isEqualTo(1);
        JsonNode json = admin.put("/api/staff/duty-roster/2026-12-16/MORNING", "{}").expectStatus(200).json();
        assertThat(json.get("staff").size()).isZero();
        assertThat(soDong("2026-12-16", "MORNING")).isZero();
    }

    @Test
    @DisplayName("ca sai hoặc ngày sai trả 400")
    void caSai() {
        var admin = client().staff("admin@chuctu.vn");
        admin.put("/api/staff/duty-roster/2026-12-16/NIGHT", "{}").expectStatus(400);
        admin.put("/api/staff/duty-roster/16-12-2026/MORNING", "{}").expectStatus(400);
    }

    @Test
    @DisplayName("hôm nay tính theo giờ Việt Nam")
    void homNayTheoGioVietNam() {
        // 06:30 ngày 15/12 giờ Việt Nam là 23:30 ngày 14/12 giờ UTC
        clock.set(VnTime.slotInstant(LocalDate.of(2026, 12, 15), "06:30"));
        User bs = createUser("DOCTOR");
        client().staff().put("/api/staff/duty-roster/2026-12-15/MORNING", ids(bs)).expectStatus(200);
        JsonNode res = client().staff("admin@chuctu.vn").put("/api/staff/duty-roster/2026-12-14/MORNING", ids(bs))
                .expectStatus(409).json();
        assertThat(res.get("error").get("code").stringValue()).isEqualTo("PAST_DATE");
    }

    @Test
    @DisplayName("chép tuần trước: bỏ ô đã có, người bị khoá không chép và ô không được tính")
    void chepTuanTruoc() {
        User bs = createUser("DOCTOR");
        User ktv = createUser("TECHNICIAN");
        User tt = createUser("RECEPTIONIST");
        xep("2026-12-14", "MORNING", bs);
        xep("2026-12-14", "AFTERNOON", ktv);
        xep("2026-12-16", "MORNING", ktv);
        xep("2026-12-17", "AFTERNOON", tt);
        jdbc.update("UPDATE users SET is_active = 0 WHERE id = ?", tt.getId());
        xep("2026-12-21", "AFTERNOON", bs);
        JsonNode res = client().staff("admin@chuctu.vn").post("/api/admin/duty-roster/copy-week", java.util.Map.of("week", "2026-12-23"))
                .expectStatus(200).json();
        assertThat(res.get("copied").intValue()).isEqualTo(2);
        // Ô nguồn: 14/12 sáng, 14/12 chiều, 16/12 sáng; ô 17/12 chiều chỉ có người bị khoá nên không tính
        assertThat(res.get("source").intValue()).isEqualTo(3);
        assertThat(soDong("2026-12-21", "MORNING")).isEqualTo(1);
        assertThat(soDong("2026-12-23", "MORNING")).isEqualTo(1);
        assertThat(soDong("2026-12-21", "AFTERNOON")).isEqualTo(1);
        assertThat(soDong("2026-12-24", "AFTERNOON")).isZero();
        assertThat(jdbc.queryForObject("SELECT user_id FROM duty_shifts WHERE duty_date = '2026-12-21' AND shift = 'AFTERNOON'", Long.class))
                .isEqualTo(bs.getId());
    }

    @Test
    @DisplayName("chép tuần trước bỏ qua ngày đã qua")
    void chepBoQuaNgayDaQua() {
        clock.set(VnTime.slotInstant(LocalDate.of(2026, 12, 23), "09:00"));
        User bs = createUser("DOCTOR");
        xep("2026-12-14", "MORNING", bs);
        xep("2026-12-15", "MORNING", bs);
        xep("2026-12-16", "MORNING", bs);
        JsonNode res = client().staff("admin@chuctu.vn").post("/api/admin/duty-roster/copy-week", java.util.Map.of("week", "2026-12-21"))
                .expectStatus(200).json();
        assertThat(res.get("copied").intValue()).isEqualTo(1);
        assertThat(res.get("source").intValue()).isEqualTo(3);
        assertThat(soDong("2026-12-21", "MORNING")).isZero();
        assertThat(soDong("2026-12-22", "MORNING")).isZero();
        assertThat(soDong("2026-12-23", "MORNING")).isEqualTo(1);
    }

    @Test
    @DisplayName("chép tuần trước khi mọi ô đích đã có người: không chép ô nào nhưng vẫn đếm ô nguồn")
    void chepKhiDaDayO() {
        User bs = createUser("DOCTOR");
        User ktv = createUser("TECHNICIAN");
        xep("2026-12-15", "MORNING", bs);
        xep("2026-12-16", "AFTERNOON", bs);
        xep("2026-12-22", "MORNING", ktv);
        xep("2026-12-23", "AFTERNOON", ktv);
        JsonNode res = client().staff("admin@chuctu.vn").post("/api/admin/duty-roster/copy-week", java.util.Map.of("week", "2026-12-21"))
                .expectStatus(200).json();
        assertThat(res.get("copied").intValue()).isZero();
        assertThat(res.get("source").intValue()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT user_id FROM duty_shifts WHERE duty_date = '2026-12-22' AND shift = 'MORNING'", Long.class))
                .isEqualTo(ktv.getId());
    }

    @Test
    @DisplayName("tuần trước trống thì source bằng 0")
    void chepTuanTruocTrong() {
        JsonNode res = client().staff("admin@chuctu.vn").post("/api/admin/duty-roster/copy-week", java.util.Map.of("week", "2026-12-21"))
                .expectStatus(200).json();
        assertThat(res.get("copied").intValue()).isZero();
        assertThat(res.get("source").intValue()).isZero();
    }

    @Test
    @DisplayName("chỉ admin chép được tuần trước")
    void chepChiAdmin() {
        client().staff().post("/api/admin/duty-roster/copy-week", java.util.Map.of("week", "2026-12-21")).expectStatus(403);
    }
}
