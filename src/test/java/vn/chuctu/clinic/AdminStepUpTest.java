package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Thao tác trên tài khoản Quản trị viên khác phải nhập mã gửi tới email người thao tác. */
class AdminStepUpTest extends IntegrationTest {

    private TestClient admin;
    private String b;

    @BeforeEach
    void prepare() {
        admin = client().staff("admin@chuctu.vn");
        b = String.valueOf(createUser("ADMIN").getId());
    }

    private String roleOf(String id) {
        return jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, Long.parseLong(id));
    }

    /** Qua 60 giây chờ giữa hai lần xin mã. */
    private void waitResend() {
        clock.set(clock.instant().plus(61, ChronoUnit.SECONDS));
    }

    private static String code(TestClient.Result res) {
        return res.json().get("devCode").stringValue();
    }

    private static String errorCode(TestClient.Result res) {
        return res.json().get("error").get("code").stringValue();
    }

    @Test
    @DisplayName("đổi vai trò Quản trị viên khác: lần đầu gửi mã, nhập đúng mã mới đổi")
    void doiVaiTroCanMa() {
        JsonNode sent = admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR")).expectStatus(202).json();
        assertThat(sent.get("otpRequired").booleanValue()).isTrue();
        assertThat(sent.get("email").stringValue()).isEqualTo("admin@chuctu.vn");
        assertThat(sent.get("devCode").stringValue()).matches("^\\d{6}$");
        assertThat(roleOf(b)).isEqualTo("ADMIN");

        admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR", "code", sent.get("devCode").stringValue()))
                .expectStatus(200);
        assertThat(roleOf(b)).isEqualTo("DOCTOR");
    }

    @Test
    @DisplayName("sửa thông tin, khoá, đặt lại mật khẩu Quản trị viên khác cũng cần mã")
    void suaKhoaDatLaiCanMa() {
        String path = "/api/admin/accounts/" + b;
        String c = code(admin.patch(path, body("fullName", "Quản Trị Hai")).expectStatus(202));
        assertThat(jdbc.queryForObject("SELECT full_name FROM users WHERE id = ?", String.class, Long.parseLong(b)))
                .isEqualTo("Tài khoản ADMIN");
        admin.patch(path, body("fullName", "Quản Trị Hai", "code", c)).expectStatus(200);
        assertThat(jdbc.queryForObject("SELECT full_name FROM users WHERE id = ?", String.class, Long.parseLong(b)))
                .isEqualTo("Quản Trị Hai");

        waitResend();
        c = code(admin.post(path + "/reset-password", body("tempPassword", "MatKhauTam1")).expectStatus(202));
        admin.post(path + "/reset-password", body("tempPassword", "MatKhauTam1", "code", c)).expectStatus(200);

        waitResend();
        c = code(admin.post(path + "/lock", body()).expectStatus(202));
        assertThat(jdbc.queryForObject("SELECT is_active FROM users WHERE id = ?", Boolean.class, Long.parseLong(b))).isTrue();
        admin.post(path + "/lock", body("code", c)).expectStatus(200);
        assertThat(jdbc.queryForObject("SELECT is_active FROM users WHERE id = ?", Boolean.class, Long.parseLong(b))).isFalse();

        // Mở khoá không cần mã
        admin.post(path + "/unlock", body()).expectStatus(200);
    }

    @Test
    @DisplayName("khoá không gửi body vẫn xin mã")
    void khoaKhongBody() {
        admin.send("POST", "/api/admin/accounts/" + b + "/lock", null).expectStatus(202);
    }

    @Test
    @DisplayName("mã sai thì không đổi")
    void maSai() {
        String c = code(admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR")).expectStatus(202));
        String wrong = c.equals("000000") ? "111111" : "000000";
        var res = admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR", "code", wrong)).expectStatus(400);
        assertThat(errorCode(res)).isEqualTo("CODE_WRONG");
        assertThat(roleOf(b)).isEqualTo("ADMIN");
    }

    @Test
    @DisplayName("đổi nội dung sau khi nhận mã thì mã không dùng được, không tốn lượt nhập")
    void maKhongKhopNoiDung() {
        String c = code(admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR")).expectStatus(202));
        var res = admin.put("/api/admin/accounts/" + b + "/role", body("role", "TECHNICIAN", "code", c)).expectStatus(400);
        assertThat(errorCode(res)).isEqualTo("CODE_MISMATCH");
        assertThat(roleOf(b)).isEqualTo("ADMIN");
        admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR", "code", c)).expectStatus(200);
        assertThat(roleOf(b)).isEqualTo("DOCTOR");
    }

    @Test
    @DisplayName("mã xin cho một Quản trị viên không dùng được cho Quản trị viên khác")
    void maKhongDungChoDichKhac() {
        String c2 = String.valueOf(createUser("ADMIN").getId());
        String c = code(admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR")).expectStatus(202));
        var res = admin.put("/api/admin/accounts/" + c2 + "/role", body("role", "DOCTOR", "code", c)).expectStatus(400);
        assertThat(errorCode(res)).isEqualTo("CODE_MISMATCH");
        assertThat(roleOf(c2)).isEqualTo("ADMIN");
    }

    @Test
    @DisplayName("mật khẩu tạm khác lúc xin mã thì mã không dùng được")
    void matKhauTamKhac() {
        String path = "/api/admin/accounts/" + b + "/reset-password";
        String c = code(admin.post(path, body("tempPassword", "MatKhauTam1")).expectStatus(202));
        assertThat(errorCode(admin.post(path, body("tempPassword", "MatKhauTam2", "code", c)).expectStatus(400)))
                .isEqualTo("CODE_MISMATCH");
        // Không lưu mật khẩu tạm dạng rõ khi chờ mã
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM verification_codes WHERE register_data LIKE '%MatKhauTam%'",
                Integer.class)).isZero();
    }

    @Test
    @DisplayName("xin mã lần hai trong 60 giây thì phải chờ")
    void guiLaiTrong60Giay() {
        admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR")).expectStatus(202);
        admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR")).expectStatus(429);
        assertThat(roleOf(b)).isEqualTo("ADMIN");
    }

    @Test
    @DisplayName("mã hết hạn thì không đổi")
    void maHetHan() {
        String c = code(admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR")).expectStatus(202));
        clock.set(Instant.now().plus(1, ChronoUnit.HOURS));
        var res = admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR", "code", c)).expectStatus(400);
        assertThat(errorCode(res)).isEqualTo("CODE_EXPIRED");
        assertThat(roleOf(b)).isEqualTo("ADMIN");
    }

    @Test
    @DisplayName("thao tác trên Tiếp tân, Bác sĩ, KTV không cần mã")
    void nhanVienKhongCanMa() {
        String doctor = String.valueOf(createUser("DOCTOR").getId());
        String path = "/api/admin/accounts/" + doctor;
        admin.put(path + "/role", body("role", "TECHNICIAN")).expectStatus(200);
        admin.patch(path, body("fullName", "Kỹ Thuật Viên Mới")).expectStatus(200);
        admin.post(path + "/reset-password", body("tempPassword", "MatKhauTam1")).expectStatus(200);
        admin.post(path + "/lock", body()).expectStatus(200);
    }

    @Test
    @DisplayName("Quản trị viên tự sửa thông tin của mình không cần mã")
    void tuSuaKhongCanMa() {
        String self = String.valueOf(users.findAll().stream().filter(u -> "admin@chuctu.vn".equals(u.getEmail())).findFirst()
                .orElseThrow().getId());
        admin.patch("/api/admin/accounts/" + self, body("fullName", "Quản Trị Chính")).expectStatus(200);
    }
}
