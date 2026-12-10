package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.common.VnTime;
import vn.chuctu.clinic.patient.Patient;
import vn.chuctu.clinic.patient.PatientRepository;

/** Tài khoản website của bệnh nhân do tiếp tân tạo hoặc gắn tại quầy. */
class CounterAccountTest extends IntegrationTest {

    @Autowired PatientRepository patients;

    private static final String PHONE = "0909111222";

    private static String errorCode(TestClient.Result res) {
        return res.json().get("error").get("code").stringValue();
    }

    private static String errorMessage(TestClient.Result res) {
        return res.json().get("error").get("message").stringValue();
    }

    private static final String ADDRESS = "12 Lê Lợi, Phường Bến Thành, TP. Hồ Chí Minh";

    /** Đủ các ô bắt buộc như lúc đăng ký trên website: họ tên, số điện thoại, ngày sinh, giới tính, địa chỉ. */
    private static Map<String, Object> fullForm(String phone) {
        return body("fullName", "Nguyễn Thị Lan", "phone", phone, "dob", "1960-03-15", "gender", "NU", "address", ADDRESS);
    }

    /** Tiếp tân tạo hồ sơ Nguyễn Thị Lan (kèm tài khoản). */
    private JsonNode createAtCounter() {
        return client().staff().post("/api/staff/patients", fullForm(PHONE)).expectStatus(201).json();
    }

    // ---------- Tạo hồ sơ tại quầy là tạo tài khoản ----------

    @Test
    @DisplayName("tạo hồ sơ là tạo luôn tài khoản: tài khoản USER đủ thông tin như hồ sơ, hồ sơ là Bản thân")
    void taoHoSoLaTaoTaiKhoan() {
        JsonNode res = createAtCounter();
        assertThat(res.get("account").stringValue()).isEqualTo("CREATED");
        User user = users.findUserByPhone(PHONE).orElseThrow();
        assertThat(user.getRole()).isEqualTo("USER");
        assertThat(user.getFullName()).isEqualTo("Nguyễn Thị Lan");
        assertThat(user.getGender()).isEqualTo("NU");
        assertThat(user.getDob()).isEqualTo(LocalDate.of(1960, 3, 15));
        assertThat(user.getAddress()).isEqualTo(ADDRESS);
        JsonNode patient = res.get("patient");
        assertThat(patient.get("userId").stringValue()).isEqualTo(String.valueOf(user.getId()));
        assertThat(patient.get("relationship").stringValue()).isEqualTo("BAN_THAN");
        assertThat(patient.get("dob").stringValue()).startsWith("1960-03-15");
        assertThat(patient.get("address").stringValue()).isEqualTo(ADDRESS);
    }

    @Test
    @DisplayName("thiếu ngày sinh, giới tính, địa chỉ thì báo lỗi từng ô như lúc đăng ký")
    void thieuTruongBatBuoc() {
        var res = client().staff().post("/api/staff/patients", body("fullName", "Nguyễn Thị Lan", "phone", PHONE, "birthYear", 1960))
                .expectStatus(400);
        assertThat(errorCode(res)).isEqualTo("VALIDATION");
        JsonNode fields = res.json().get("error").get("fields");
        assertThat(fields.get("dob").stringValue()).isEqualTo("Vui lòng chọn đủ ngày, tháng, năm sinh.");
        assertThat(fields.get("gender").stringValue()).isEqualTo("Cô chú vui lòng chọn giới tính.");
        assertThat(fields.get("address").stringValue()).isEqualTo("Vui lòng nhập địa chỉ.");
        assertThat(users.findUserByPhone(PHONE)).isEmpty();
        assertThat(patients.count()).isZero();
    }

    @Test
    @DisplayName("email nhập kèm thì tài khoản dùng email đó; email đã thuộc tài khoản khác thì báo lỗi ô email")
    void emailCuaTaiKhoan() {
        Map<String, Object> form = fullForm(PHONE);
        form.put("email", "lan@email.com");
        client().staff().post("/api/staff/patients", form).expectStatus(201);
        assertThat(users.findUserByPhone(PHONE).orElseThrow().getEmail()).isEqualTo("lan@email.com");

        Map<String, Object> other = fullForm("0909111333");
        other.put("email", "lan@email.com");
        var res = client().staff().post("/api/staff/patients", other).expectStatus(409);
        assertThat(errorCode(res)).isEqualTo("EMAIL_TAKEN");
        assertThat(res.json().get("error").get("fields").get("email").stringValue()).isEqualTo("Email này đã dùng cho tài khoản khác.");
        assertThat(users.findUserByPhone("0909111333")).isEmpty();

        // Email của nhân viên thì tài khoản Người dùng vẫn dùng được
        Map<String, Object> staffEmail = fullForm("0909111444");
        staffEmail.put("email", "letan@chuctu.vn");
        client().staff().post("/api/staff/patients", staffEmail).expectStatus(201);
        assertThat(users.findUserByPhone("0909111444").orElseThrow().getEmail()).isEqualTo("letan@chuctu.vn");
    }

    @Test
    @DisplayName("số điện thoại trùng với nhân viên thì vẫn tạo hồ sơ và tài khoản Người dùng riêng")
    void soCuaTaiKhoanNoiBo() {
        User staffAccount = createUser("RECEPTIONIST");
        var res = client().staff().post("/api/staff/patients", fullForm(staffAccount.getPhone())).expectStatus(201).json();
        assertThat(res.get("account").stringValue()).isEqualTo("CREATED");
        User owner = users.findUserByPhone(staffAccount.getPhone()).orElseThrow();
        assertThat(owner.getId()).isNotEqualTo(staffAccount.getId());
        assertThat(res.get("patient").get("userId").stringValue()).isEqualTo(String.valueOf(owner.getId()));
        assertThat(users.findById(staffAccount.getId()).orElseThrow().getRole()).isEqualTo("RECEPTIONIST");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM patients WHERE user_id = ?", Integer.class, staffAccount.getId())).isZero();
    }

    @Test
    @DisplayName("số đã có tài khoản: chưa chọn quan hệ thì báo để tiếp tân chọn, không tạo gì")
    void soDaCoTaiKhoanChuaChonQuanHe() {
        registered(PHONE, "Trần Văn Minh");
        long before = patients.count();
        var res = client().staff().post("/api/staff/patients", fullForm(PHONE)).expectStatus(409);
        assertThat(errorCode(res)).isEqualTo("PHONE_HAS_ACCOUNT");
        assertThat(errorMessage(res)).isEqualTo(
                "Số điện thoại này đã có tài khoản của Trần Văn Minh. Chọn quan hệ để thêm hồ sơ làm người nhà của tài khoản đó.");
        assertThat(res.json().get("error").get("accountName").stringValue()).isEqualTo("Trần Văn Minh");
        assertThat(patients.count()).isEqualTo(before);
    }

    @Test
    @DisplayName("số đã có tài khoản: chọn quan hệ thì hồ sơ thành người nhà của tài khoản đó")
    void soDaCoTaiKhoanThemNguoiNha() {
        User owner = registered(PHONE, "Trần Văn Minh");
        Map<String, Object> form = fullForm(PHONE);
        form.put("relationship", "CHA_ME");
        JsonNode res = client().staff().post("/api/staff/patients", form).expectStatus(201).json();
        assertThat(res.get("account").stringValue()).isEqualTo("LINKED");
        JsonNode patient = res.get("patient");
        assertThat(patient.get("userId").stringValue()).isEqualTo(String.valueOf(owner.getId()));
        assertThat(patient.get("relationship").stringValue()).isEqualTo("CHA_ME");
        assertThat(patient.get("fullName").stringValue()).isEqualTo("Nguyễn Thị Lan");
        assertThat(users.findById(owner.getId()).orElseThrow().getFullName()).isEqualTo("Trần Văn Minh");
    }

    @Test
    @DisplayName("số đã có tài khoản có hồ sơ chính chủ: chọn Bản thân bị từ chối")
    void soDaCoTaiKhoanChonBanThan() {
        registered(PHONE, "Trần Văn Minh");
        Map<String, Object> form = fullForm(PHONE);
        form.put("relationship", "BAN_THAN");
        var res = client().staff().post("/api/staff/patients", form).expectStatus(409);
        assertThat(errorCode(res)).isEqualTo("SELF_EXISTS");
    }

    @Test
    @DisplayName("bệnh nhân có tài khoản tạo tại quầy đăng nhập bằng mã xác nhận thấy hồ sơ của mình")
    void dangNhapThayHoSo() {
        String code = createAtCounter().get("patient").get("patientCode").stringValue();
        var browser = client();
        var start = browser.post("/api/auth/login", body("phone", PHONE)).expectStatus(200).json();
        assertThat(start.get("needCode").booleanValue()).isTrue();
        browser.post("/api/auth/login/verify", body("phone", PHONE, "code", start.get("devCode").stringValue())).expectStatus(200);
        JsonNode items = browser.get("/api/me/patients").expectStatus(200).json().get("items");
        assertThat(items.size()).isEqualTo(1);
        assertThat(items.get(0).get("patientCode").stringValue()).isEqualTo(code);
    }

    @Test
    @DisplayName("tài khoản tạo tại quầy thì đăng ký trên website báo số đã có tài khoản")
    void dangKyBaoSoDaCoTaiKhoan() {
        createAtCounter();
        var res = client().post("/api/auth/register", body("fullName", "Nguyễn Thị Lan", "phone", PHONE, "dob", "1960-01-01",
                "gender", "NU", "address", ADDRESS)).expectStatus(409);
        assertThat(errorCode(res)).isEqualTo("PHONE_TAKEN");
        assertThat(errorMessage(res)).isEqualTo("Số điện thoại này đã có tài khoản. Cô chú bấm \"Đăng nhập\" để vào tài khoản.");
    }

    // ---------- Tạo/gắn tài khoản cho hồ sơ đã có ----------

    /** Hồ sơ tiếp tân tạo trước đây, chưa thuộc tài khoản nào. */
    private Patient orphan(String phone) {
        Patient p = new Patient();
        p.setPatientCode("CT-BN-TEST-" + (patients.count() + 1));
        p.setFullName("Nguyễn Thị Lan");
        p.setPhone(phone);
        p.setBirthYear(1950);
        p.setGender("NU");
        p.setAddress("Bình Thạnh");
        return patients.save(p);
    }

    /** Tài khoản người dùng có sẵn với số này (đăng ký trên website: có hồ sơ chính chủ). */
    private User registered(String phone, String fullName) {
        client().registerUser(phone, fullName);
        return users.findUserByPhone(phone).orElseThrow();
    }

    private TestClient.Result link(Patient p, String relationship) {
        return client().staff().post("/api/staff/patients/" + p.getId() + "/account", body("relationship", relationship));
    }

    @Test
    @DisplayName("hồ sơ cũ chưa có tài khoản: chọn Bản thân thì tạo tài khoản")
    void ganBanThanTaoTaiKhoan() {
        Patient p = orphan(PHONE);
        JsonNode res = link(p, "BAN_THAN").expectStatus(200).json();
        assertThat(res.get("account").stringValue()).isEqualTo("CREATED");
        User user = users.findUserByPhone(PHONE).orElseThrow();
        assertThat(user.getRole()).isEqualTo("USER");
        assertThat(user.getFullName()).isEqualTo("Nguyễn Thị Lan");
        assertThat(res.get("patient").get("userId").stringValue()).isEqualTo(String.valueOf(user.getId()));
        assertThat(res.get("patient").get("relationship").stringValue()).isEqualTo("BAN_THAN");
    }

    @Test
    @DisplayName("tài khoản chưa có hồ sơ chính chủ: gắn làm Bản thân, tài khoản lấy tên theo hồ sơ")
    void ganBanThanVaoTaiKhoanChuaCoHoSo() {
        User user = createUser("USER");
        Patient p = orphan(user.getPhone());
        JsonNode res = link(p, "BAN_THAN").expectStatus(200).json();
        assertThat(res.get("account").stringValue()).isEqualTo("LINKED");
        assertThat(users.findById(user.getId()).orElseThrow().getFullName()).isEqualTo("Nguyễn Thị Lan");
        assertThat(res.get("patient").get("fullName").stringValue()).isEqualTo("Nguyễn Thị Lan");
        assertThat(res.get("patient").get("userId").stringValue()).isEqualTo(String.valueOf(user.getId()));
    }

    @Test
    @DisplayName("tài khoản đã có hồ sơ chính chủ: chọn Bản thân bị từ chối")
    void banThanKhiDaCoHoSoChinhChu() {
        registered(PHONE, "Trần Văn Minh");
        Patient p = orphan(PHONE);
        var res = link(p, "BAN_THAN").expectStatus(409);
        assertThat(errorCode(res)).isEqualTo("SELF_EXISTS");
        assertThat(errorMessage(res))
                .isEqualTo("Tài khoản của số này đã có hồ sơ chính chủ. Chọn quan hệ người nhà để gắn hồ sơ vào tài khoản đó.");
        assertThat(patients.findById(p.getId()).orElseThrow().getUserId()).isNull();
    }

    @Test
    @DisplayName("gắn làm người nhà vào tài khoản có sẵn, thông tin hồ sơ giữ nguyên")
    void ganNguoiNha() {
        User user = registered(PHONE, "Trần Văn Minh");
        Patient p = orphan(PHONE);
        JsonNode res = link(p, "CHA_ME").expectStatus(200).json();
        assertThat(res.get("account").stringValue()).isEqualTo("LINKED");
        JsonNode patient = res.get("patient");
        assertThat(patient.get("userId").stringValue()).isEqualTo(String.valueOf(user.getId()));
        assertThat(patient.get("relationship").stringValue()).isEqualTo("CHA_ME");
        assertThat(patient.get("fullName").stringValue()).isEqualTo("Nguyễn Thị Lan");
        assertThat(patient.get("birthYear").intValue()).isEqualTo(1950);
        assertThat(users.findById(user.getId()).orElseThrow().getFullName()).isEqualTo("Trần Văn Minh");
    }

    @Test
    @DisplayName("gắn làm người nhà khi số chưa có tài khoản bị từ chối")
    void nguoiNhaKhiChuaCoTaiKhoan() {
        Patient p = orphan(PHONE);
        var res = link(p, "CON").expectStatus(409);
        assertThat(errorCode(res)).isEqualTo("NO_ACCOUNT");
        assertThat(errorMessage(res)).isEqualTo("Số điện thoại này chưa có tài khoản. Chọn \"Chính bệnh nhân\" để tạo tài khoản cho bệnh nhân.");
        assertThat(users.findUserByPhone(PHONE)).isEmpty();
    }

    @Test
    @DisplayName("tài khoản đủ 10 hồ sơ thì không gắn thêm người nhà")
    void du10HoSo() {
        User user = registered(PHONE, "Trần Văn Minh");
        for (int i = 0; i < 9; i++) {
            Patient extra = orphan("0909000" + String.format("%03d", i));
            extra.setUserId(user.getId());
            extra.setRelationship("KHAC");
            patients.save(extra);
        }
        Patient p = orphan(PHONE);
        var res = link(p, "CHA_ME").expectStatus(400);
        assertThat(errorCode(res)).isEqualTo("PROFILE_LIMIT");
        assertThat(errorMessage(res)).isEqualTo("Tài khoản này đã có đủ 10 hồ sơ khám.");
    }

    @Test
    @DisplayName("hồ sơ đã thuộc tài khoản thì không gắn lại")
    void daThuocTaiKhoan() {
        JsonNode created = createAtCounter().get("patient");
        Patient p = patients.findById(Long.parseLong(created.get("id").stringValue())).orElseThrow();
        var res = link(p, "BAN_THAN").expectStatus(409);
        assertThat(errorCode(res)).isEqualTo("ALREADY_LINKED");
        assertThat(errorMessage(res)).isEqualTo("Hồ sơ này đã thuộc một tài khoản.");
    }

    @Test
    @DisplayName("hồ sơ đang khoá thì không gắn tài khoản")
    void hoSoKhoa() {
        Patient p = orphan(PHONE);
        jdbc.update("UPDATE patients SET is_locked = 1, locked_at = UTC_TIMESTAMP(3) WHERE id = ?", p.getId());
        var res = link(p, "BAN_THAN").expectStatus(403);
        assertThat(errorMessage(res)).isEqualTo("Hồ sơ đang bị khoá nên không sửa được thông tin.");
        assertThat(users.findUserByPhone(PHONE)).isEmpty();
    }

    @Test
    @DisplayName("số trùng với nhân viên thì gắn vào tài khoản Người dùng mới, không gắn vào nhân viên")
    void soNoiBoKhongGan() {
        User staffAccount = createUser("DOCTOR");
        Patient p = orphan(staffAccount.getPhone());
        var res = link(p, "BAN_THAN").expectStatus(200).json();
        assertThat(res.get("account").stringValue()).isEqualTo("CREATED");
        User owner = users.findUserByPhone(staffAccount.getPhone()).orElseThrow();
        assertThat(owner.getId()).isNotEqualTo(staffAccount.getId());
        assertThat(res.get("patient").get("userId").stringValue()).isEqualTo(String.valueOf(owner.getId()));
        assertThat(users.findById(staffAccount.getId()).orElseThrow().getRole()).isEqualTo("DOCTOR");
    }

    @Test
    @DisplayName("hồ sơ không có số điện thoại thì không gắn")
    void khongCoSoDienThoai() {
        Patient p = orphan(null);
        var res = link(p, "BAN_THAN").expectStatus(400);
        assertThat(errorCode(res)).isEqualTo("NO_PHONE");
        assertThat(errorMessage(res)).isEqualTo("Hồ sơ chưa có số điện thoại nên không gắn được tài khoản.");
    }

    @Test
    @DisplayName("thiếu hoặc sai quan hệ thì báo lỗi ô relationship")
    void thieuQuanHe() {
        Patient p = orphan(PHONE);
        var staff = client().staff();
        var missing = staff.post("/api/staff/patients/" + p.getId() + "/account", body()).expectStatus(400);
        assertThat(errorCode(missing)).isEqualTo("VALIDATION");
        assertThat(missing.json().get("error").get("fields").get("relationship")).isNotNull();
        var wrong = staff.post("/api/staff/patients/" + p.getId() + "/account", body("relationship", "HANG_XOM")).expectStatus(400);
        assertThat(wrong.json().get("error").get("fields").get("relationship")).isNotNull();
    }

    @Test
    @DisplayName("bác sĩ và kỹ thuật viên không gọi được")
    void phanQuyen() {
        Patient p = orphan(PHONE);
        loginAs(createUser("DOCTOR")).post("/api/staff/patients/" + p.getId() + "/account", body("relationship", "BAN_THAN"))
                .expectStatus(403);
        loginAs(createUser("TECHNICIAN")).post("/api/staff/patients/" + p.getId() + "/account", body("relationship", "BAN_THAN"))
                .expectStatus(403);
        assertThat(users.findUserByPhone(PHONE)).isEmpty();
    }

    @Test
    @DisplayName("gắn xong, bệnh nhân thấy kết quả khám cũ trong lịch sử")
    void thayKetQuaCu() {
        Patient p = orphan(PHONE);
        var staff = clinicStaff();
        Long staffId = jdbc.queryForObject("SELECT id FROM users WHERE role = 'RECEPTIONIST'", Long.class);
        LocalDate date = VnTime.today(Instant.now());
        jdbc.update("INSERT INTO appointments (ticket_code, patient_id, service_type, slot_date, slot_start, expected_time, source, "
                + "created_by, created_at, updated_at) VALUES ('CT-PK-Q-1', ?, 'CHAM_CUU', ?, '08:00', ?, 'COUNTER', ?, UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))",
                p.getId(), date, java.sql.Timestamp.from(VnTime.slotInstant(date, "08:00")), staffId);
        long appt = jdbc.queryForObject("SELECT id FROM appointments WHERE ticket_code = 'CT-PK-Q-1'", Long.class);
        checkIn(staff, appt).expectStatus(200);
        callIn(staff, appt);
        staff.post("/api/staff/appointments/" + appt + "/record", body("diagnosis", "Đau lưng", "advice", "Nghỉ ngơi")).expectStatus(201);

        link(p, "BAN_THAN").expectStatus(200);
        var patient = loginAs(users.findUserByPhone(PHONE).orElseThrow());
        JsonNode history = patient.get("/api/me/history").expectStatus(200).json();
        assertThat(history.toString()).contains("Đau lưng");
        patient.get("/api/me/appointments/" + appt + "/result").expectStatus(200);
    }
}
