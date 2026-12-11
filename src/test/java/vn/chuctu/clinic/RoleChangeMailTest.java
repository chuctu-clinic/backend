package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import vn.chuctu.clinic.account.User;

/** Tài khoản nội bộ bị đổi vai trò nhận email báo: vai trò cũ, mới, người đổi, thời điểm. */
@TestPropertySource(properties = {
        "EMAIL_PROVIDER=smtp",
        "SMTP_HOST=smtp.example.invalid",
        "SMTP_USER=phongkham@example.com",
        "SMTP_PASS=khong-gui-that",
        "MAIL_FROM=Phòng khám Chúc Từ <phongkham@example.com>"})
class RoleChangeMailTest extends IntegrationTest {

    private User staffWithEmail(String role, String email) {
        User u = createUser(role);
        jdbc.update("UPDATE users SET email = ? WHERE id = ?", email, u.getId());
        return u;
    }

    private java.util.List<FakeMail.Message> to(String email) {
        return mail.sent.stream().filter(m -> m.to().equals(email)).toList();
    }

    @Test
    @DisplayName("đổi Bác sĩ sang Kỹ thuật viên thì bác sĩ nhận email báo")
    void doiVaiTroGuiEmail() {
        // 14:05 ngày 11/12/2026 giờ Việt Nam
        clock.set(Instant.parse("2026-12-11T07:05:00Z"));
        User doctor = staffWithEmail("DOCTOR", "bacsi.hai@email.com");
        client().staff("admin@chuctu.vn").put("/api/admin/accounts/" + doctor.getId() + "/role", body("role", "TECHNICIAN"))
                .expectStatus(200);
        var sent = to("bacsi.hai@email.com");
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).subject()).isEqualTo("Phòng khám Chúc Từ - Vai trò tài khoản đã thay đổi");
        String adminName = jdbc.queryForObject("SELECT full_name FROM users WHERE email = 'admin@chuctu.vn'", String.class);
        assertThat(sent.get(0).text()).contains("đã được đổi từ Bác sĩ sang Kỹ thuật viên bởi " + adminName
                + " (admin@chuctu.vn) lúc 14:05 ngày 11/12/2026");
        assertThat(sent.get(0).html()).contains("Bác sĩ").contains("Kỹ thuật viên");
    }

    @Test
    @DisplayName("đổi vai trò Quản trị viên khác (qua mã) thì người đó nhận email báo")
    void doiVaiTroAdminGuiEmail() {
        User b = staffWithEmail("ADMIN", "quantri.hai@email.com");
        var admin = client().staff("admin@chuctu.vn");
        admin.put("/api/admin/accounts/" + b.getId() + "/role", body("role", "RECEPTIONIST")).expectStatus(202);
        Matcher m = Pattern.compile("Mã xác nhận: (\\d{6})").matcher(to("admin@chuctu.vn").get(0).text());
        assertThat(m.find()).isTrue();
        admin.put("/api/admin/accounts/" + b.getId() + "/role", body("role", "RECEPTIONIST", "code", m.group(1))).expectStatus(200);
        assertThat(to("quantri.hai@email.com")).hasSize(1);
        assertThat(to("quantri.hai@email.com").get(0).text()).contains("từ Quản trị viên sang Tiếp tân");
    }

    @Test
    @DisplayName("chọn lại đúng vai trò đang có thì không gửi email")
    void khongDoiThiKhongBao() {
        User doctor = staffWithEmail("DOCTOR", "bacsi.ba@email.com");
        client().staff("admin@chuctu.vn").put("/api/admin/accounts/" + doctor.getId() + "/role", body("role", "DOCTOR"))
                .expectStatus(200);
        assertThat(to("bacsi.ba@email.com")).isEmpty();
    }

    @Test
    @DisplayName("gửi email báo lỗi thì vẫn đổi vai trò")
    void guiLoiVanDoi() {
        User doctor = staffWithEmail("DOCTOR", "bacsi.bon@email.com");
        mail.failing = true;
        client().staff("admin@chuctu.vn").put("/api/admin/accounts/" + doctor.getId() + "/role", body("role", "TECHNICIAN"))
                .expectStatus(200);
        assertThat(jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, doctor.getId())).isEqualTo("TECHNICIAN");
    }
}
