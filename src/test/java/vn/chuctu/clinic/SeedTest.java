package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.env.MockEnvironment;
import vn.chuctu.clinic.common.AppProperties;
import vn.chuctu.clinic.seed.Seeder;

/** Seeder (seed.js). IntegrationTest đã chạy Seeder.run(false) một lần trước mỗi test, như seed() trong helpers.js của Node. */
class SeedTest extends IntegrationTest {

    @Autowired Seeder seeder;

    private static AppProperties production(Map<String, String> vars) {
        MockEnvironment env = new MockEnvironment().withProperty("NODE_ENV", "production")
                .withProperty("JWT_SECRET", "mot-chuoi-ngau-nhien-rieng-dai-hon-32-ky-tu-abc");
        vars.forEach(env::withProperty);
        return new AppProperties(env);
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    @Test
    @DisplayName("[java] seed chạy hai lần không tạo trùng (tài khoản nội bộ, 4 trang thông tin)")
    void seed_chay_hai_lan_khong_tao_trung() {
        assertThat(count("users")).isEqualTo(2);
        assertThat(count("posts")).isEqualTo(4);
        seeder.run(false);
        seeder.run(false);
        assertThat(count("users")).isEqualTo(2);
        assertThat(count("posts")).isEqualTo(4);
        assertThat(jdbc.queryForList("SELECT slug FROM posts ORDER BY id", String.class))
                .containsExactly("gioi-thieu", "dich-vu", "huong-dan", "lien-he");
        assertThat(jdbc.queryForList("SELECT category FROM posts", String.class)).containsOnly("TRANG");
        assertThat(jdbc.queryForList("SELECT status FROM posts", String.class)).containsOnly("PUBLISHED");
        assertThat(jdbc.queryForList("SELECT role FROM users ORDER BY id", String.class))
                .containsExactly("ADMIN", "RECEPTIONIST");
    }

    @Test
    @DisplayName("[java] tài khoản đã có thì giữ nguyên, kể cả mật khẩu")
    void existingAccountKept() {
        jdbc.update("UPDATE users SET full_name = 'Tên đã đổi', password_hash = 'giu-nguyen' WHERE role = 'ADMIN'");
        seeder.run(false);
        assertThat(jdbc.queryForObject("SELECT full_name FROM users WHERE role = 'ADMIN'", String.class)).isEqualTo("Tên đã đổi");
        assertThat(jdbc.queryForObject("SELECT password_hash FROM users WHERE role = 'ADMIN'", String.class)).isEqualTo("giu-nguyen");
    }

    @Test
    @DisplayName("[java] production thiếu mật khẩu Admin thì báo lỗi (khớp seed.js)")
    void production_thieu_mat_khau_admin_bao_loi() {
        jdbc.update("DELETE FROM posts");
        jdbc.update("DELETE FROM users");
        assertThatThrownBy(() -> seeder.run(false, production(Map.of())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Đặt SEED_ADMIN_PASSWORD trong biến môi trường để tạo tài khoản Quản trị viên đầu tiên");
        assertThatThrownBy(() -> seeder.run(false, production(Map.of("SEED_ADMIN_PASSWORD", AppProperties.SAMPLE_STAFF_PASSWORD))))
                .hasMessage("SEED_ADMIN_PASSWORD phải khác mật khẩu mẫu và dài ít nhất 8 ký tự khi chạy production");
        assertThatThrownBy(() -> seeder.run(false, production(Map.of("SEED_ADMIN_PASSWORD", "ngan"))))
                .hasMessage("SEED_ADMIN_PASSWORD phải khác mật khẩu mẫu và dài ít nhất 8 ký tự khi chạy production");
        assertThat(count("users")).isZero();
    }

    @Test
    @DisplayName("[java] production có mật khẩu Admin, không có mật khẩu Tiếp tân thì chỉ tạo Admin")
    void productionWithoutReceptionistPassword() {
        jdbc.update("DELETE FROM posts");
        jdbc.update("DELETE FROM users");
        Seeder.SeedResult result = seeder.run(false, production(Map.of("SEED_ADMIN_PASSWORD", "mat-khau-rieng-1")));
        assertThat(result.receptionist()).isNull();
        assertThat(jdbc.queryForList("SELECT role FROM users", String.class)).containsExactly("ADMIN");
        assertThat(count("posts")).isEqualTo(4);
    }

    @Test
    @DisplayName("[java] demo có một kỹ thuật viên dùng chung số với một Người dùng, mỗi bên đăng nhập theo cách riêng")
    void demoNhanVienTrungSoNguoiDung() {
        seeder.run(true);
        assertThat(jdbc.queryForList("SELECT role FROM users WHERE phone = '0908000002' ORDER BY role", String.class))
                .containsExactly("TECHNICIAN", "USER");
        client().staff("ktv5@chuctu.vn");
        client().post("/api/auth/login", Map.of("phone", "0908000002")).expectStatus(200);
    }

    @Test
    @DisplayName("[java] chế độ demo tạo dữ liệu mẫu đúng sức chứa khung giờ và chỉ tạo một lần")
    void demoSeedConsistent() {
        seeder.run(true);
        long users = count("users");
        long appointments = count("appointments");
        assertThat(count("posts")).isEqualTo(4 + 3 + 1);
        assertThat(appointments).isGreaterThan(50);
        assertThat(count("medical_records")).isGreaterThan(20);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE phone = '0987654321'", Long.class)).isEqualTo(1);

        // Số chỗ giữ của mỗi khung = số phiếu chưa huỷ, không khung nào vượt 6
        List<Map<String, Object>> mismatched = jdbc.queryForList(
                "SELECT s.slot_date, s.start_time, s.`count`, "
                        + "(SELECT COUNT(*) FROM appointments a WHERE a.slot_date = s.slot_date AND a.slot_start = s.start_time "
                        + " AND a.status <> 'CANCELLED') AS active FROM slot_counters s "
                        + "HAVING `count` <> active OR `count` > 6");
        assertThat(mismatched).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointments a WHERE a.status <> 'CANCELLED' AND NOT EXISTS "
                + "(SELECT 1 FROM slot_counters s WHERE s.slot_date = a.slot_date AND s.start_time = a.slot_start)", Long.class))
                .isZero();
        // Khung 9:00 ngày mai đã đủ chỗ; hàng đợi có 4 người trong phòng, chỗ 3 trống
        assertThat(jdbc.queryForObject("SELECT `count` FROM slot_counters WHERE start_time = '09:00' AND slot_date = ?",
                Integer.class, java.time.LocalDate.now(vn.chuctu.clinic.common.VnTime.ZONE).plusDays(1))).isEqualTo(6);
        assertThat(jdbc.queryForList("SELECT seat_no FROM checkins WHERE status = 'IN_ROOM' ORDER BY seat_no", Integer.class))
                .containsExactly(1, 2, 4, 5);
        assertThat(jdbc.queryForObject("SELECT `value` FROM settings WHERE name = 'queue.autoInvite'", String.class))
                .isEqualTo("false");
        // Hồ sơ khoá: một khách tại quầy và người cha trong tài khoản mẫu
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM patients WHERE is_locked = 1", Long.class)).isEqualTo(2);
        assertThat(count("patients")).isGreaterThan(60);

        seeder.run(true);
        assertThat(count("users")).isEqualTo(users);
        assertThat(count("appointments")).isEqualTo(appointments);
    }

    @Test
    @DisplayName("[java] dữ liệu demo theo đúng quy tắc: phiếu kết quả có lời khuyên và do bác sĩ lập, lượt có điều trị đủ chỉ định và kỹ thuật viên, mỗi bước khám đều có người")
    void demoTheoQuyTac() {
        seeder.run(true);
        String doctors = "(SELECT id FROM users WHERE role = 'DOCTOR')";
        String technicians = "(SELECT id FROM users WHERE role = 'TECHNICIAN')";
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM medical_records WHERE advice IS NULL OR advice = ''", Long.class)).isZero();
        // Phiếu do bác sĩ lập, tên bác sĩ trên phiếu là tên người lập
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM medical_records r WHERE NOT EXISTS (SELECT 1 FROM users u WHERE "
                + "u.id = r.recorded_by AND u.role = 'DOCTOR' AND u.full_name COLLATE utf8mb4_0900_ai_ci = r.doctor_name COLLATE "
                + "utf8mb4_0900_ai_ci)", Long.class)).isZero();
        // Mọi lượt có phiếu kết quả đều đã khám sơ bộ đủ mục bắt buộc
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM medical_records r JOIN checkins c ON c.id = r.checkin_id "
                + "WHERE c.doctor_id IS NULL OR c.symptoms IS NULL OR c.prelim_pulse IS NULL OR c.prelim_blood_pressure IS NULL "
                + "OR c.prelim_diagnosis IS NULL", Long.class)).isZero();
        // Lượt có chỉ định điều trị: đủ nội dung chỉ định và kỹ thuật viên; lượt kết luận thẳng thì không có kỹ thuật viên
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM medical_records r JOIN checkins c ON c.id = r.checkin_id "
                + "WHERE c.treatment_kinds IS NOT NULL AND (c.treatment_order IS NULL OR c.technician_id IS NULL OR c.technician_id NOT IN "
                + technicians + ")", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM medical_records r JOIN checkins c ON c.id = r.checkin_id "
                + "WHERE c.treatment_kinds IS NULL AND c.technician_id IS NOT NULL", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM medical_records r JOIN checkins c ON c.id = r.checkin_id "
                + "WHERE c.treatment_kinds IS NULL", Long.class)).isPositive();
        // Người đang điều trị, chờ điều trị, chờ kết luận: đủ mục khám bắt buộc và có kỹ thuật viên
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM checkins WHERE status IN ('WAITING_TREATMENT', 'IN_ROOM', 'WAITING_CONCLUSION') "
                + "AND (doctor_id IS NULL OR symptoms IS NULL OR prelim_pulse IS NULL OR prelim_blood_pressure IS NULL OR prelim_diagnosis IS NULL "
                + "OR treatment_order IS NULL OR technician_id NOT IN " + technicians + ")", Long.class)).isZero();
        // Tiền sử chỉ gồm tên mục bác sĩ tích ở form, không có ghi chú chi tiết (form không có ô nhập chi tiết)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM medical_records WHERE medical_history LIKE '%:%'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM checkins WHERE medical_history LIKE '%:%'", Long.class)).isZero();
        // Màn kết luận hiện lại tiền sử bác sĩ ghi lúc khám sơ bộ
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM checkins WHERE status IN ('WAITING_TREATMENT', 'IN_ROOM', 'WAITING_CONCLUSION') "
                + "AND (medical_history IS NULL OR medical_history = '')", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM checkins WHERE status = 'WAITING_CONCLUSION' AND (treated_at IS NULL "
                + "OR seat_no IS NOT NULL)", Long.class)).isZero();
        // Hàng chờ khám chung: người đang chờ chưa có bác sĩ, người đang khám có bác sĩ đã gọi
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM checkins WHERE status = 'WAITING' AND doctor_id IS NOT NULL", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM checkins WHERE status = 'EXAMINING' AND (doctor_id IS NULL "
                + "OR doctor_id NOT IN " + doctors + ")", Long.class)).isZero();
        // Mỗi bước của lượt khám hôm nay đều có người; mỗi bác sĩ đang khám nhiều nhất một người
        for (String stage : List.of("WAITING", "EXAMINING", "WAITING_TREATMENT", "IN_ROOM", "WAITING_CONCLUSION", "COMPLETED")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM checkins WHERE status = ? AND visit_date = ?", Long.class, stage,
                    java.time.LocalDate.now(vn.chuctu.clinic.common.VnTime.ZONE))).as(stage).isPositive();
        }
        assertThat(jdbc.queryForList("SELECT doctor_id FROM checkins WHERE status = 'EXAMINING' GROUP BY doctor_id HAVING COUNT(*) > 1"))
                .isEmpty();
        // Phiếu trong ngày: phiếu đang ở bước khám nào thì trạng thái phiếu khớp bước đó
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM checkins c JOIN appointments a ON a.id = c.appointment_id WHERE "
                + "(c.status = 'WAITING' AND a.status <> 'CHECKED_IN') OR (c.status = 'COMPLETED' AND a.status <> 'COMPLETED') OR "
                + "(c.status IN ('EXAMINING', 'WAITING_TREATMENT', 'IN_ROOM', 'WAITING_CONCLUSION') AND a.status <> 'IN_PROGRESS')",
                Long.class)).isZero();
        // Có phiếu kết quả đã sửa, phiếu tự huỷ vì không đến, phiếu đổi giờ, tài khoản nhân viên đã khoá
        assertThat(count("medical_record_edits")).isPositive();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointments WHERE cancel_reason = ? AND cancelled_by IS NULL", Long.class,
                vn.chuctu.clinic.appointment.AppointmentService.NO_SHOW_REASON)).isPositive();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointments WHERE rescheduled_from_id IS NOT NULL", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE is_active = 0 AND role <> 'USER'", Long.class)).isEqualTo(1);
        // Mỗi hồ sơ nhiều nhất một phiếu còn hiệu lực mỗi ngày
        assertThat(jdbc.queryForList("SELECT patient_id, slot_date FROM appointments WHERE status <> 'CANCELLED' "
                + "GROUP BY patient_id, slot_date HAVING COUNT(*) > 1")).isEmpty();
        // Tài khoản mẫu 0987654321: 4 hồ sơ, đủ trạng thái phiếu người dùng thấy
        assertThat(jdbc.queryForList("SELECT DISTINCT a.status FROM appointments a JOIN users u ON u.id = a.user_id WHERE u.phone = '0987654321'",
                String.class)).contains("BOOKED", "CHECKED_IN", "COMPLETED", "CANCELLED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM patients p JOIN users u ON u.id = p.user_id WHERE u.phone = '0987654321'",
                Long.class)).isEqualTo(4);
    }
}
