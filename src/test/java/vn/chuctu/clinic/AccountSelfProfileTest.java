package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.chuctu.clinic.patient.Patient;
import vn.chuctu.clinic.patient.PatientRepository;

/** [java] Tài khoản người dùng luôn có hồ sơ chính chủ: đổi vai trò sang Người dùng, tiếp tân tạo hồ sơ trùng số tài khoản. */
class AccountSelfProfileTest extends IntegrationTest {

    private static final String TEMP = "MatKhauTam1";

    @Autowired PatientRepository patients;

    private TestClient admin() {
        return client().staff("admin@chuctu.vn");
    }

    private long idOf(String phone) {
        return jdbc.queryForObject("SELECT id FROM users WHERE phone = ?", Long.class, phone);
    }

    private int selfProfiles(long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM patients WHERE user_id = ? AND relationship = 'BAN_THAN'", Integer.class, userId);
    }

    private long newReceptionist(TestClient admin, String phone) {
        admin.post("/api/admin/accounts", body("fullName", "Lễ Tân Cũ", "phone", phone, "role", "RECEPTIONIST", "email",
                phone + "@chuctu.vn", "tempPassword", TEMP, "dob", "1980-05-10", "gender", "NU", "address", "12 Lê Lợi, Phường Bến Thành, TP. Hồ Chí Minh")).expectStatus(201);
        return idOf(phone);
    }

    @Test
    @DisplayName("[java] tiếp tân tạo hồ sơ trùng số của tài khoản chưa có hồ sơ: hồ sơ thành hồ sơ chính chủ, người dùng thấy trên website")
    void tiepTanTaoHoSoNoiTaiKhoan() {
        var user = client().registerUser();
        long userId = idOf("0911000001");
        // Dữ liệu cũ: tài khoản người dùng bị mất hồ sơ chính chủ
        jdbc.update("DELETE FROM patients WHERE user_id = ?", userId);

        var created = client().staff().post("/api/staff/patients", body("fullName", "Người Dùng Thử", "dob", "1960-01-01", "gender", "NU", "address", "Hà Nội", "phone", "0911000001"))
                .expectStatus(201).json().get("patient");

        assertThat(created.get("userId").stringValue()).isEqualTo(String.valueOf(userId));
        assertThat(created.get("relationship").stringValue()).isEqualTo("BAN_THAN");
        var mine = user.get("/api/me/patients").expectStatus(200).json().get("items");
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).get("id").stringValue()).isEqualTo(created.get("id").stringValue());
    }

    @Test
    @DisplayName("[java] số của tài khoản nội bộ thì tiếp tân vẫn tạo được hồ sơ, hồ sơ không thuộc tài khoản nhân viên")
    void soTaiKhoanNoiBoKhongNoi() {
        var admin = admin();
        long staffId = newReceptionist(admin, "0920000103");
        client().staff().post("/api/staff/patients", body("fullName", "Người Khác", "dob", "1970-01-01", "gender", "NU", "address", "Hà Nội", "phone", "0920000103"))
                .expectStatus(201);
        assertThat(selfProfiles(staffId)).isZero();
    }
}
