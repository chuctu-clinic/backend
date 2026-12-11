package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/** Mã xác nhận thao tác trên Quản trị viên khác đi qua email thật (FakeMail thay bộ gửi). */
@TestPropertySource(properties = {
        "EMAIL_PROVIDER=smtp",
        "SMTP_HOST=smtp.example.invalid",
        "SMTP_USER=phongkham@example.com",
        "SMTP_PASS=khong-gui-that",
        "MAIL_FROM=Phòng khám Chúc Từ <phongkham@example.com>"})
class AdminStepUpMailTest extends IntegrationTest {

    @Test
    @DisplayName("mã gửi tới email người thao tác, không gửi cho người bị thao tác, mã trong thư dùng được")
    void maGuiToiNguoiThaoTac() {
        TestClient admin = client().staff("admin@chuctu.vn");
        String b = String.valueOf(createUser("ADMIN").getId());
        JsonNode sent = admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR")).expectStatus(202).json();
        assertThat(sent.get("devCode")).isNull();
        assertThat(mail.sent).hasSize(1);
        assertThat(mail.sent.get(0).to()).isEqualTo("admin@chuctu.vn");
        assertThat(mail.sent.get(0).subject()).contains("thao tác quản trị");
        assertThat(mail.sent.get(0).text()).contains("đổi vai trò của tài khoản Quản trị viên Tài khoản ADMIN");

        Matcher m = Pattern.compile("Mã xác nhận: (\\d{6})").matcher(mail.sent.get(0).text());
        assertThat(m.find()).isTrue();
        admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR", "code", m.group(1))).expectStatus(200);
    }

    @Test
    @DisplayName("gửi email mã lỗi thì không đổi gì")
    void guiMaLoiKhongDoi() {
        TestClient admin = client().staff("admin@chuctu.vn");
        String b = String.valueOf(createUser("ADMIN").getId());
        mail.failing = true;
        var res = admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR")).expectStatus(502);
        assertThat(res.json().get("error").get("code").stringValue()).isEqualTo("EMAIL_FAILED");
        assertThat(jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, Long.parseLong(b))).isEqualTo("ADMIN");
    }
}
