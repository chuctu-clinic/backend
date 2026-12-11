package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Cổng từ test/admin-accounts.test.js (quản lý tài khoản của Admin), kèm các test [java] cho điểm Node không có. */
class AdminAccountsTest extends IntegrationTest {

    private static final String TEMP = "MatKhauTam@1";

    private TestClient admin() {
        return client().staff("admin@chuctu.vn");
    }

    private TestClient.Result staffLogin(String identifier, String password) {
        return client().post("/api/auth/staff/login", body("identifier", identifier, "password", password));
    }

    private static Map<String, Object> newAccount(Object... overrides) {
        Map<String, Object> out = body("fullName", "Tài Khoản Mới", "phone", "0920000001", "role", "USER", "dob", "1965-04-20", "gender", "NAM",
                "address", "12 Lê Lợi, Phường Bến Thành, TP. Hồ Chí Minh");
        out.putAll(body(overrides));
        return out;
    }

    private String idOf(String phone) {
        return String.valueOf(jdbc.queryForObject("SELECT id FROM users WHERE phone = ?", Long.class, phone));
    }

    private String idOfRole(String role) {
        return String.valueOf(jdbc.queryForObject("SELECT id FROM users WHERE role = ?", Long.class, role));
    }

    private String column(String column, String id) {
        return jdbc.queryForObject("SELECT " + column + " FROM users WHERE id = ?", String.class, Long.parseLong(id));
    }

    private static String errorCode(TestClient.Result res) {
        return res.json().get("error").get("code").stringValue();
    }

    private static JsonNode fields(TestClient.Result res) {
        return res.json().get("error").get("fields");
    }

    private static List<String> ids(JsonNode list) {
        List<String> out = new ArrayList<>();
        for (JsonNode item : list.get("items")) out.add(item.get("id").stringValue());
        return out;
    }

    private static JsonNode list(TestClient admin, String query) {
        return admin.get("/api/admin/accounts?" + query.replace(" ", "%20")).expectStatus(200).json();
    }

    // ---------- Phân quyền Quản lý tài khoản (BR.05, BR.10, BR.31) ----------

    @Test
    @DisplayName("chỉ Admin dùng được")
    void chiAdminDungDuoc() {
        var receptionist = client().staff();
        var user = client().registerUser();
        client().get("/api/admin/accounts").expectStatus(401);
        receptionist.get("/api/admin/accounts").expectStatus(403);
        user.get("/api/admin/accounts").expectStatus(403);
        receptionist.post("/api/admin/accounts", newAccount()).expectStatus(403);
        user.put("/api/admin/accounts/" + idOf("0911000001") + "/role", body("role", "ADMIN", "tempPassword", TEMP)).expectStatus(403);
        assertThat(column("role", idOf("0911000001"))).isEqualTo("USER");
    }

    // ---------- Tạo và sửa tài khoản (UC.8.1 – UC.8.3) ----------

    @Test
    @DisplayName("tài khoản người dùng có sẵn hồ sơ chính chủ, không có mật khẩu")
    void nguoiDungCoHoSoChinhChu() {
        var account = admin().post("/api/admin/accounts", newAccount()).expectStatus(201).json().get("account");
        assertThat(account.get("role").stringValue()).isEqualTo("USER");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM patients WHERE user_id = ? AND relationship = 'BAN_THAN'", Integer.class,
                Long.parseLong(account.get("id").stringValue()))).isEqualTo(1);
        assertThat(column("password_hash", account.get("id").stringValue())).isNull();
    }

    @Test
    @DisplayName("tạo tài khoản (trừ Quản trị viên) phải nhập ngày sinh, giới tính, địa chỉ như lúc đăng ký trên website")
    void nguoiDungBatBuocDuTruong() {
        var admin = admin();
        var res = admin.post("/api/admin/accounts", body("fullName", "Tài Khoản Mới", "phone", "0920000001", "role", "USER"))
                .expectStatus(400);
        JsonNode fields = res.json().get("error").get("fields");
        assertThat(fields.get("dob").stringValue()).isEqualTo("Vui lòng chọn đủ ngày, tháng, năm sinh.");
        assertThat(fields.get("gender").stringValue()).isEqualTo("Cô chú vui lòng chọn giới tính.");
        assertThat(fields.get("address").stringValue()).isEqualTo("Vui lòng nhập địa chỉ.");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE phone = '0920000001'", Integer.class)).isZero();
        // Tiếp tân, bác sĩ, kỹ thuật viên cũng phải nhập đủ các ô này
        for (String role : List.of("RECEPTIONIST", "DOCTOR", "TECHNICIAN")) {
            var staff = admin.post("/api/admin/accounts", body("fullName", "Nhân Viên Mới", "phone", "0920000002", "role", role,
                    "email", "nv2@chuctu.vn", "tempPassword", TEMP)).expectStatus(400);
            JsonNode staffFields = staff.json().get("error").get("fields");
            assertThat(staffFields.has("dob")).as(role).isTrue();
            assertThat(staffFields.has("gender")).as(role).isTrue();
            assertThat(staffFields.has("address")).as(role).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE phone = '0920000002'", Integer.class)).isZero();
        // Quản trị viên không cần các ô này
        admin.post("/api/admin/accounts", body("fullName", "Quản Trị Mới", "phone", "0920000003", "role", "ADMIN",
                "email", "qt3@chuctu.vn", "tempPassword", TEMP)).expectStatus(201);
    }

    @Test
    @DisplayName("tạo tài khoản Người dùng là tạo luôn hồ sơ chính chủ đủ thông tin")
    void nguoiDungCoHoSoDuThongTin() {
        var account = admin().post("/api/admin/accounts", newAccount()).expectStatus(201).json().get("account");
        long id = Long.parseLong(account.get("id").stringValue());
        assertThat(column("dob", String.valueOf(id))).startsWith("1965-04-20");
        assertThat(column("gender", String.valueOf(id))).isEqualTo("NAM");
        assertThat(column("address", String.valueOf(id))).isEqualTo("12 Lê Lợi, Phường Bến Thành, TP. Hồ Chí Minh");
        var self = jdbc.queryForMap("SELECT full_name, phone, dob, gender, address FROM patients WHERE user_id = ? AND relationship = 'BAN_THAN'", id);
        assertThat(self.get("full_name")).isEqualTo("Tài Khoản Mới");
        assertThat(self.get("phone")).isEqualTo("0920000001");
        assertThat(String.valueOf(self.get("dob"))).startsWith("1965-04-20");
        assertThat(self.get("gender")).isEqualTo("NAM");
        assertThat(self.get("address")).isEqualTo("12 Lê Lợi, Phường Bến Thành, TP. Hồ Chí Minh");
    }

    @Test
    @DisplayName("nhân viên được dùng số của Người dùng, hai Người dùng không được trùng số")
    void soNhanVienDuocTrung() {
        var admin = admin();
        admin.post("/api/admin/accounts", newAccount()).expectStatus(201);
        admin.post("/api/admin/accounts", newAccount("role", "DOCTOR", "email", "bs9@chuctu.vn", "tempPassword", TEMP)).expectStatus(201);
        admin.post("/api/admin/accounts", newAccount("role", "TECHNICIAN", "email", "ktv9@chuctu.vn", "tempPassword", TEMP)).expectStatus(201);
        var dup = admin.post("/api/admin/accounts", newAccount("fullName", "Người Khác")).expectStatus(409);
        assertThat(errorCode(dup)).isEqualTo("PHONE_TAKEN");
        var other = admin.post("/api/admin/accounts", newAccount("phone", "0920000002")).expectStatus(201).json().get("account");
        String otherId = other.get("id").stringValue();
        String bsId = String.valueOf(jdbc.queryForObject("SELECT id FROM users WHERE email = 'bs9@chuctu.vn'", Long.class));
        // Đổi số bác sĩ thành số của một Người dùng: được
        admin.patch("/api/admin/accounts/" + bsId, body("phone", "0920000002")).expectStatus(200);
        // Đổi số Người dùng thành số của Người dùng khác: 409
        var clash = admin.patch("/api/admin/accounts/" + otherId, body("phone", "0920000001")).expectStatus(409);
        assertThat(errorCode(clash)).isEqualTo("PHONE_TAKEN");
    }

    @Test
    @DisplayName("tạo tài khoản bác sĩ lưu ngày sinh, giới tính, địa chỉ nhưng không tạo hồ sơ khám")
    void noiBoLuuThongTinHoSo() {
        var account = admin().post("/api/admin/accounts", newAccount("role", "DOCTOR", "email", "bsmoi@chuctu.vn", "tempPassword", TEMP))
                .expectStatus(201).json().get("account");
        String id = account.get("id").stringValue();
        assertThat(column("dob", id)).startsWith("1965-04-20");
        assertThat(column("gender", id)).isEqualTo("NAM");
        assertThat(column("address", id)).isEqualTo("12 Lê Lợi, Phường Bến Thành, TP. Hồ Chí Minh");
        assertThat(account.get("gender").stringValue()).isEqualTo("NAM");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM patients WHERE user_id = ?", Integer.class, Long.parseLong(id))).isZero();
    }

    @Test
    @DisplayName("tài khoản nội bộ cần mật khẩu tạm và phải đổi khi đăng nhập lần đầu (BR.33)")
    void noiBoCanMatKhauTam() {
        var admin = admin();
        var data = newAccount("role", "RECEPTIONIST", "email", "moi@chuctu.vn");
        var res = admin.post("/api/admin/accounts", data).expectStatus(400);
        assertThat(fields(res).has("tempPassword")).isTrue();
        // A16: thiếu mật khẩu tạm khi tạo tài khoản nội bộ trả mã PASSWORD_REQUIRED
        assertThat(res.json().get("error").get("code").stringValue()).isEqualTo("PASSWORD_REQUIRED");
        var withShort = new LinkedHashMap<>(data);
        withShort.put("tempPassword", "ngan");
        admin.post("/api/admin/accounts", withShort).expectStatus(400);

        var withTemp = new LinkedHashMap<>(data);
        withTemp.put("tempPassword", TEMP);
        admin.post("/api/admin/accounts", withTemp).expectStatus(201);
        assertThat(column("must_change_password", idOf("0920000001"))).isEqualTo("1");
        staffLogin("moi@chuctu.vn", TEMP).expectStatus(200);
        staffLogin("moi@chuctu.vn", "SaiMatKhau@1").expectStatus(401);
    }

    @Test
    @DisplayName("tài khoản nội bộ bắt buộc có email để dùng Quên mật khẩu")
    void noiBoBatBuocEmail() {
        var admin = admin();
        for (String role : List.of("RECEPTIONIST", "ADMIN")) {
            var res = admin.post("/api/admin/accounts", newAccount("role", role, "tempPassword", TEMP)).expectStatus(400);
            assertThat(errorCode(res)).isEqualTo("EMAIL_REQUIRED");
            assertThat(fields(res).has("email")).isTrue();
            admin.post("/api/admin/accounts", newAccount("role", role, "tempPassword", TEMP, "email", "")).expectStatus(400);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE phone = '0920000001'", Integer.class)).isZero();
        // Tài khoản người dùng vẫn không cần email
        admin.post("/api/admin/accounts", newAccount()).expectStatus(201);
    }

    @Test
    @DisplayName("không xoá được email của tài khoản nội bộ, tài khoản người dùng thì được")
    void khongXoaEmailNoiBo() {
        var admin = admin();
        String receptionist = idOfRole("RECEPTIONIST");
        admin.patch("/api/admin/accounts/" + receptionist, "{\"email\":\"\"}").expectStatus(400);
        admin.patch("/api/admin/accounts/" + receptionist, "{\"email\":null}").expectStatus(400);
        assertThat(column("email", receptionist)).isEqualTo("letan@chuctu.vn");

        var account = admin.post("/api/admin/accounts", newAccount("email", "nguoidung@chuctu.vn")).expectStatus(201).json().get("account");
        admin.patch("/api/admin/accounts/" + account.get("id").stringValue(), "{\"email\":\"\"}").expectStatus(200);
    }

    @Test
    @DisplayName("[java] email được trùng giữa Người dùng và tài khoản nội bộ")
    void emailTrungGiuaHaiLoai() {
        var admin = admin();
        var user = admin.post("/api/admin/accounts", newAccount("email", "chung@email.com")).expectStatus(201).json().get("account");
        var staff = admin.post("/api/admin/accounts", newAccount("phone", "0920000009", "role", "RECEPTIONIST", "email", "Chung@Email.com",
                "tempPassword", TEMP)).expectStatus(201).json().get("account");
        assertThat(staff.get("email").stringValue()).isEqualTo("chung@email.com");
        // Sửa email sang email của tài khoản loại kia cũng được
        admin.patch("/api/admin/accounts/" + user.get("id").stringValue(), body("email", "letan@chuctu.vn")).expectStatus(200);
        // Đăng nhập nội bộ bằng email đó vào đúng tài khoản nhân viên
        staffLogin("chung@email.com", TEMP).expectStatus(200);
        staffLogin("letan@chuctu.vn", "ChucTu@2026").expectStatus(200);
    }

    @Test
    @DisplayName("số điện thoại không trùng Người dùng khác, email không trùng tài khoản cùng loại")
    void khongTrungSoVaEmail() {
        var admin = admin();
        var first = admin.post("/api/admin/accounts", newAccount("role", "RECEPTIONIST", "email", "a@chuctu.vn", "tempPassword", TEMP))
                .expectStatus(201).json().get("account");
        var second = admin.post("/api/admin/accounts", newAccount("phone", "0920000002")).expectStatus(201).json().get("account");
        admin.post("/api/admin/accounts", newAccount("phone", "0920000003")).expectStatus(201);

        var dup = admin.post("/api/admin/accounts", newAccount("phone", "0920000002")).expectStatus(409);
        assertThat(errorCode(dup)).isEqualTo("PHONE_TAKEN");
        var phone = admin.patch("/api/admin/accounts/" + second.get("id").stringValue(), body("phone", "0920000003"))
                .expectStatus(409);
        assertThat(errorCode(phone)).isEqualTo("PHONE_TAKEN");
        // Email không trùng trong cùng loại tài khoản
        admin.patch("/api/admin/accounts/" + second.get("id").stringValue(), body("email", "nd@email.com")).expectStatus(200);
        var thirdUser = admin.post("/api/admin/accounts", newAccount("phone", "0920000004", "email", "ND@email.com")).expectStatus(409);
        assertThat(errorCode(thirdUser)).isEqualTo("EMAIL_TAKEN");
        var staffDup = admin.post("/api/admin/accounts", newAccount("phone", "0920000005", "role", "DOCTOR", "email", "a@chuctu.vn",
                "tempPassword", TEMP)).expectStatus(409);
        assertThat(errorCode(staffDup)).isEqualTo("EMAIL_TAKEN");
        // Giữ nguyên số của chính mình thì không tính là trùng
        admin.patch("/api/admin/accounts/" + first.get("id").stringValue(),
                body("phone", first.get("phone").stringValue(), "fullName", "Tên Đã Sửa")).expectStatus(200);
    }

    @Test
    @DisplayName("lọc danh sách theo vai trò, trạng thái, từ khoá")
    void locDanhSach() {
        var admin = admin();
        var account = admin.post("/api/admin/accounts", newAccount("fullName", "Người Cần Tìm")).expectStatus(201).json().get("account");
        String id = account.get("id").stringValue();
        admin.post("/api/admin/accounts/" + id + "/lock", Map.of()).expectStatus(200);

        assertThat(ids(list(admin, "q=Cần Tìm"))).containsExactly(id);
        assertThat(ids(list(admin, "status=locked"))).containsExactly(id);
        for (JsonNode item : list(admin, "role=ADMIN").get("items")) assertThat(item.get("role").stringValue()).isEqualTo("ADMIN");
        assertThat(ids(list(admin, "status=active"))).doesNotContain(id);
        assertThat(list(admin, "").get("roleCounts").get("USER").intValue()).isEqualTo(1);
    }

    @Test
    @DisplayName("[java] ký tự % và _ trong từ khoá tìm đúng nghĩa đen")
    void javaTimKiemKyTuDacBiet() {
        var admin = admin();
        var plain = admin.post("/api/admin/accounts", newAccount("fullName", "Nguyen Van Abc")).expectStatus(201).json().get("account");
        var literal = admin.post("/api/admin/accounts", newAccount("phone", "0920000002", "fullName", "Giam 50%_off")).expectStatus(201)
                .json().get("account");
        assertThat(ids(list(admin, "q=50%25_off"))).containsExactly(literal.get("id").stringValue());
        assertThat(ids(list(admin, "q=%25"))).containsExactly(literal.get("id").stringValue());
        assertThat(ids(list(admin, "q=_"))).containsExactly(literal.get("id").stringValue());
        assertThat(ids(list(admin, "q=Nguyen"))).containsExactly(plain.get("id").stringValue());
    }

    @Test
    @DisplayName("[java] total và trang hai của danh sách tài khoản")
    void javaPhanTrang() {
        var admin = admin();
        for (int i = 1; i <= 3; i++) {
            admin.post("/api/admin/accounts", newAccount("phone", "092000010" + i, "fullName", "Khach " + i)).expectStatus(201);
        }
        // 2 tài khoản nội bộ mẫu + 3 người dùng
        var first = list(admin, "limit=2");
        assertThat(first.get("total").intValue()).isEqualTo(5);
        assertThat(first.get("page").intValue()).isEqualTo(1);
        assertThat(first.get("items").size()).isEqualTo(2);
        var second = list(admin, "limit=2&page=2");
        assertThat(second.get("page").intValue()).isEqualTo(2);
        assertThat(second.get("total").intValue()).isEqualTo(5);
        assertThat(second.get("items").size()).isEqualTo(2);
        assertThat(ids(second)).doesNotContainAnyElementsOf(ids(first));
        assertThat(list(admin, "limit=2&page=3").get("items").size()).isEqualTo(1);
    }

    @Test
    @DisplayName("không tìm thấy tài khoản thì báo 404")
    void khongTimThay() {
        admin().get("/api/admin/accounts/000000000000000000000000").expectStatus(404);
    }

    // ---------- Khoá tài khoản (BR.33) ----------

    @Test
    @DisplayName("khoá xong thì phiên đang mở bị huỷ, không đăng nhập được; mở khoá thì đăng nhập lại được")
    void khoaVaMoKhoa() {
        var admin = admin();
        var user = client().registerUser();
        user.get("/api/me").expectStatus(200);
        String id = idOf("0911000001");

        admin.post("/api/admin/accounts/" + id + "/lock", Map.of()).expectStatus(200);
        user.get("/api/me").expectStatus(401);
        user.post("/api/auth/login", body("phone", "0911000001")).expectStatus(403);

        admin.post("/api/admin/accounts/" + id + "/unlock", Map.of()).expectStatus(200);
        // Phiên cũ đã bị huỷ lúc khoá, mở khoá không tự khôi phục
        user.get("/api/me").expectStatus(401);
        user.post("/api/auth/login", body("phone", "0911000001")).expectStatus(200);
        user.get("/api/me").expectStatus(200);
    }

    @Test
    @DisplayName("không tự khoá tài khoản đang đăng nhập")
    void khongTuKhoa() {
        var admin = admin();
        String me = idOfRole("ADMIN");
        admin.post("/api/admin/accounts/" + me + "/lock", Map.of()).expectStatus(400);
        assertThat(column("is_active", me)).isEqualTo("1");
    }

    // ---------- Đổi vai trò và đặt lại mật khẩu (BR.32, UC.8.5) ----------

    @Test
    @DisplayName("đổi vai trò sang Bác sĩ, Kỹ thuật viên và ngược lại; tạo thẳng tài khoản Bác sĩ, Kỹ thuật viên")
    void doiVaiTroBacSiKyThuatVien() {
        var admin = admin();
        String receptionist = idOfRole("RECEPTIONIST");
        for (String role : List.of("DOCTOR", "TECHNICIAN", "RECEPTIONIST", "DOCTOR")) {
            var account = admin.put("/api/admin/accounts/" + receptionist + "/role", body("role", role)).expectStatus(200).json().get("account");
            assertThat(account.get("role").stringValue()).isEqualTo(role);
            assertThat(column("role", receptionist)).isEqualTo(role);
        }
        var created = admin.post("/api/admin/accounts", newAccount("role", "DOCTOR", "phone", "0920000009", "email", "bs2@chuctu.vn",
                "tempPassword", TEMP)).expectStatus(201).json().get("account");
        assertThat(created.get("role").stringValue()).isEqualTo("DOCTOR");
        JsonNode counts = admin.get("/api/admin/accounts").expectStatus(200).json().get("roleCounts");
        assertThat(counts.get("DOCTOR").intValue()).isEqualTo(2);
    }

    @Test
    @DisplayName("đã có mật khẩu thì đổi vai trò không cần mật khẩu tạm")
    void daCoMatKhauKhongCanTam() {
        var admin = admin();
        String receptionist = idOfRole("RECEPTIONIST");
        admin.put("/api/admin/accounts/" + receptionist + "/role", body("role", "ADMIN")).expectStatus(200);
        assertThat(column("role", receptionist)).isEqualTo("ADMIN");
    }

    @Test
    @DisplayName("không đổi vai trò giữa Người dùng và nội bộ, giữa các vai trò nội bộ thì được")
    void khongDoiQuaRanhGioi() {
        var admin = admin();
        client().registerUser();
        String user = idOf("0911000001");
        String doctor = String.valueOf(createUser("DOCTOR").getId());
        for (var c : List.of(new String[] {user, "DOCTOR"}, new String[] {user, "ADMIN"}, new String[] {doctor, "USER"})) {
            var res = admin.put("/api/admin/accounts/" + c[0] + "/role", body("role", c[1])).expectStatus(400);
            assertThat(errorCode(res)).isEqualTo("ROLE_CROSS");
            assertThat(res.json().get("error").get("message").stringValue())
                    .isEqualTo("Không đổi được giữa Người dùng và tài khoản nội bộ. Cô chú tạo tài khoản mới cho vai trò này.");
        }
        assertThat(column("role", user)).isEqualTo("USER");
        assertThat(column("role", doctor)).isEqualTo("DOCTOR");
        admin.put("/api/admin/accounts/" + doctor + "/role", body("role", "TECHNICIAN")).expectStatus(200);
        admin.put("/api/admin/accounts/" + doctor + "/role", body("role", "ADMIN")).expectStatus(200);
        assertThat(column("role", doctor)).isEqualTo("ADMIN");
        // Tự hạ mình xuống Người dùng vẫn báo lỗi tự hạ quyền như cũ
        var self = admin.put("/api/admin/accounts/" + idOf("0900000001") + "/role", body("role", "USER")).expectStatus(400);
        assertThat(self.json().get("error").get("message").stringValue()).isEqualTo("Không tự hạ quyền tài khoản đang đăng nhập.");
    }

    @Test
    @DisplayName("Admin không tự hạ quyền chính mình, vai trò lạ bị từ chối")
    void khongTuHaQuyen() {
        var admin = admin();
        String me = idOfRole("ADMIN");
        admin.put("/api/admin/accounts/" + me + "/role", body("role", "RECEPTIONIST")).expectStatus(400);
        admin.put("/api/admin/accounts/" + me + "/role", body("role", "THANH_VIEN")).expectStatus(400);
        assertThat(column("role", me)).isEqualTo("ADMIN");
    }

    @Test
    @DisplayName("đặt lại mật khẩu: mật khẩu cũ hết tác dụng, phải đổi khi đăng nhập")
    void datLaiMatKhau() {
        var admin = admin();
        String receptionist = idOfRole("RECEPTIONIST");
        admin.post("/api/admin/accounts/" + receptionist + "/reset-password", body("tempPassword", TEMP)).expectStatus(200);

        staffLogin("letan@chuctu.vn", "ChucTu@2026").expectStatus(401);
        staffLogin("letan@chuctu.vn", TEMP).expectStatus(200);
        assertThat(column("must_change_password", receptionist)).isEqualTo("1");
    }

    @Test
    @DisplayName("đặt lại mật khẩu thì phiên cũ của người đó không làm việc được nữa")
    void datLaiMatKhauPhienCu() {
        var admin = admin();
        var staff = client().staff();
        staff.get("/api/staff/queue").expectStatus(200);
        admin.post("/api/admin/accounts/" + idOfRole("RECEPTIONIST") + "/reset-password", body("tempPassword", TEMP)).expectStatus(200);
        staff.get("/api/staff/queue").expectStatus(403);
    }

    @Test
    @DisplayName("không tự đặt lại mật khẩu, tiếp tân không gọi được, mật khẩu tạm phải đủ dài")
    void datLaiMatKhauRangBuoc() {
        var admin = admin();
        var staff = client().staff();
        String me = idOfRole("ADMIN");
        String receptionist = idOfRole("RECEPTIONIST");
        admin.post("/api/admin/accounts/" + me + "/reset-password", body("tempPassword", TEMP)).expectStatus(400);
        admin.post("/api/admin/accounts/" + receptionist + "/reset-password", body("tempPassword", "ngan")).expectStatus(400);
        staff.post("/api/admin/accounts/" + me + "/reset-password", body("tempPassword", TEMP)).expectStatus(403);
    }

    @Test
    @DisplayName("tài khoản người dùng không có mật khẩu để đặt lại")
    void nguoiDungKhongCoMatKhau() {
        var admin = admin();
        client().registerUser();
        admin.post("/api/admin/accounts/" + idOf("0911000001") + "/reset-password", body("tempPassword", TEMP)).expectStatus(400);
    }

    // ---------- [java] ----------

    @Test
    @DisplayName("[java] đổi vai trò có hiệu lực ở yêu cầu kế tiếp của người đó")
    void javaDoiVaiTroCoHieuLucNgay() {
        var admin = admin();
        var receptionist = client().staff();
        // Danh sách xếp lịch trực chỉ dành cho tiếp tân và admin: đổi sang Bác sĩ thì bị từ chối ngay
        receptionist.get("/api/staff/duty-roster/candidates").expectStatus(200);
        admin.put("/api/admin/accounts/" + idOfRole("RECEPTIONIST") + "/role", body("role", "DOCTOR")).expectStatus(200);
        receptionist.get("/api/staff/duty-roster/candidates").expectStatus(403);
    }

    @Test
    @DisplayName("[java] email dài quá 700 ký tự báo VALIDATION ở ô email, đúng 700 thì nhận")
    void javaEmailQuaDai() {
        var admin = admin();
        String atLimit = "a".repeat(700 - "@chuctu.vn".length()) + "@chuctu.vn";
        String tooLong = "a".repeat(701 - "@chuctu.vn".length()) + "@chuctu.vn";
        assertThat(atLimit).hasSize(700);

        var create = admin.post("/api/admin/accounts", newAccount("email", tooLong)).expectStatus(400);
        assertThat(errorCode(create)).isEqualTo("VALIDATION");
        assertThat(fields(create).get("email").stringValue()).isNotEmpty();

        String receptionist = idOfRole("RECEPTIONIST");
        var update = admin.patch("/api/admin/accounts/" + receptionist, body("email", tooLong)).expectStatus(400);
        assertThat(errorCode(update)).isEqualTo("VALIDATION");
        assertThat(fields(update).has("email")).isTrue();
        assertThat(column("email", receptionist)).isEqualTo("letan@chuctu.vn");

        // Quên mật khẩu chỉ đọc email nên giữ cách của Node: trả lời như thường, không báo lỗi độ dài
        client().post("/api/auth/staff/forgot-password", body("email", tooLong)).expectStatus(200);
        var change = client().staff().post("/api/staff/account/email", body("email", tooLong, "currentPassword", "ChucTu@2026")).expectStatus(400);
        assertThat(fields(change).has("email")).isTrue();

        admin.post("/api/admin/accounts", newAccount("email", atLimit)).expectStatus(201);
        assertThat(column("email", idOf("0920000001"))).isEqualTo(atLimit);
    }

    @Test
    @DisplayName("[java] sửa tài khoản giữ nguyên các ô không gửi lên")
    void javaSuaChiGhiCotDaDoi() {
        var admin = admin();
        var account = admin.post("/api/admin/accounts", newAccount()).expectStatus(201).json().get("account");
        String id = account.get("id").stringValue();
        jdbc.update("UPDATE users SET address = 'Địa chỉ mới', last_login_at = UTC_TIMESTAMP(3) WHERE id = ?", Long.parseLong(id));

        admin.patch("/api/admin/accounts/" + id, body("fullName", "Tên Sau Khi Sửa")).expectStatus(200);
        assertThat(column("full_name", id)).isEqualTo("Tên Sau Khi Sửa");
        assertThat(column("address", id)).isEqualTo("Địa chỉ mới");
        assertThat(column("last_login_at", id)).isNotNull();
    }
}
