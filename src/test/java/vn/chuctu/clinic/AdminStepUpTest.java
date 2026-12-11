package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import vn.chuctu.clinic.account.AccountService;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.common.ApiException;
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

    private int adminCodes() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM verification_codes WHERE purpose = 'ADMIN_ACTION'", Integer.class);
    }

    @Test
    @DisplayName("sửa email trùng tài khoản khác thì báo ngay, không gửi mã")
    void emailTrungKhongXinMa() {
        jdbc.update("UPDATE users SET email = 'quantri2@chuctu.vn' WHERE id = ?", Long.parseLong(b));
        admin.patch("/api/admin/accounts/" + b, body("email", "letan@chuctu.vn")).expectStatus(409);
        assertThat(adminCodes()).isZero();
    }

    @Test
    @DisplayName("thông tin đã bị người khác sửa thì báo ngay, không gửi mã")
    void duLieuCuKhongXinMa() {
        var res = admin.patch("/api/admin/accounts/" + b, body("fullName", "Quản Trị Hai", "expectedUpdatedAt", "2020-01-01T00:00:00.000Z"))
                .expectStatus(409);
        assertThat(errorCode(res)).isEqualTo("STALE");
        assertThat(adminCodes()).isZero();
    }

    @Test
    @DisplayName("đổi Quản trị viên sang Người dùng thì báo ROLE_CROSS ngay, không gửi mã")
    void roleCrossKhongXinMa() {
        var res = admin.put("/api/admin/accounts/" + b + "/role", body("role", "USER")).expectStatus(400);
        assertThat(errorCode(res)).isEqualTo("ROLE_CROSS");
        assertThat(adminCodes()).isZero();
    }

    @Test
    @DisplayName("mã đúng nhưng thao tác lỗi ở bước lưu thì mã vẫn còn để thử lại")
    void loiKhiLuuKhongMatMa() {
        jdbc.update("UPDATE users SET email = 'quantri2@chuctu.vn' WHERE id = ?", Long.parseLong(b));
        String c = code(admin.patch("/api/admin/accounts/" + b, body("email", "moi@chuctu.vn")).expectStatus(202));
        // Trong lúc chờ mã, email đó bị gán cho tài khoản khác
        jdbc.update("UPDATE users SET email = 'moi@chuctu.vn' WHERE email = 'letan@chuctu.vn'");
        admin.patch("/api/admin/accounts/" + b, body("email", "moi@chuctu.vn", "code", c)).expectStatus(409);
        jdbc.update("UPDATE users SET email = 'letan@chuctu.vn' WHERE email = 'moi@chuctu.vn' AND id <> ?", Long.parseLong(b));
        admin.patch("/api/admin/accounts/" + b, body("email", "moi@chuctu.vn", "code", c)).expectStatus(200);
    }

    @Autowired AccountService accounts;

    private User adminUser() {
        return users.findAll().stream().filter(u -> "admin@chuctu.vn".equals(u.getEmail())).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("mã gửi dạng số thì báo lỗi ô mã, không xin mã mới")
    void maKhongPhaiChuoi() {
        var res = admin.put("/api/admin/accounts/" + b + "/role", "{\"role\":\"DOCTOR\",\"code\":123456}").expectStatus(400);
        assertThat(errorCode(res)).isEqualTo("VALIDATION");
        assertThat(res.json().get("error").get("fields").get("code").stringValue()).isEqualTo("Expected string, received number");
        assertThat(adminCodes()).isZero();
    }

    @Test
    @DisplayName("tài khoản vừa thành Quản trị viên sau bước kiểm mã thì thao tác không mã bị từ chối")
    void dichVuaThanhAdmin() {
        User me = adminUser();
        long id = Long.parseLong(b);
        // Giả lập: lúc kiểm, đích chưa là Quản trị viên nên không cần mã (confirmed = false); lúc làm, đích đã là Quản trị viên
        for (Runnable action : java.util.List.<Runnable>of(
                () -> accounts.setAccountActive(me, id, false, false),
                () -> accounts.resetPassword(me, id, "MatKhauTam1", false),
                () -> accounts.setRole(me, id, "DOCTOR", false),
                () -> accounts.updateAccount(me, id, new vn.chuctu.clinic.account.AccountForms.UpdateData(
                        vn.chuctu.clinic.common.Opt.of("Tên Mới"), vn.chuctu.clinic.common.Opt.absent(),
                        vn.chuctu.clinic.common.Opt.absent(), vn.chuctu.clinic.common.Opt.absent(), null), false))) {
            assertThatThrownBy(action::run).isInstanceOf(ApiException.class)
                    .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("NEEDS_CONFIRM"));
        }
        assertThat(roleOf(b)).isEqualTo("ADMIN");
        assertThat(jdbc.queryForObject("SELECT is_active FROM users WHERE id = ?", Boolean.class, id)).isTrue();
        assertThat(jdbc.queryForObject("SELECT full_name FROM users WHERE id = ?", String.class, id)).isEqualTo("Tài khoản ADMIN");
    }

    @Test
    @DisplayName("mã thao tác quản trị không tính vào giới hạn mã quên mật khẩu")
    void gioiHanRieng() {
        for (int i = 0; i < 5; i++) {
            admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR")).expectStatus(202);
            waitResend();
        }
        admin.put("/api/admin/accounts/" + b + "/role", body("role", "DOCTOR")).expectStatus(429);
        client().post("/api/auth/staff/forgot-password", body("email", "admin@chuctu.vn")).expectStatus(200);
    }
}
