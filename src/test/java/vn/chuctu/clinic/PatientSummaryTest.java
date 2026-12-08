package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import vn.chuctu.clinic.common.VnTime;

/** Tổng hợp hồ sơ bệnh án của một hồ sơ (trang mở từ mã QR): GET /api/me/patients/{id}/summary. */
class PatientSummaryTest extends IntegrationTest {

    private int seq;

    /** Phiếu hôm nay của hồ sơ thuộc tài khoản, tạo thẳng trong database. */
    private long todayAppointment(String patientId) {
        seq++;
        long patient = Long.parseLong(patientId);
        Long staffId = jdbc.queryForObject("SELECT id FROM users WHERE role = 'RECEPTIONIST'", Long.class);
        Long userId = jdbc.queryForObject("SELECT user_id FROM patients WHERE id = ?", Long.class, patient);
        LocalDate date = VnTime.today(Instant.now());
        jdbc.update("INSERT INTO appointments (ticket_code, user_id, patient_id, service_type, slot_date, slot_start, expected_time, source, "
                + "created_by, created_at, updated_at) VALUES (?, ?, ?, 'CHAM_CUU', ?, '08:00', ?, 'ONLINE', ?, UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))",
                "CT-PK-S-" + seq, userId, patient, date, java.sql.Timestamp.from(VnTime.slotInstant(date, "08:00")), staffId);
        return jdbc.queryForObject("SELECT id FROM appointments WHERE ticket_code = ?", Long.class, "CT-PK-S-" + seq);
    }

    private long checkinIdOf(long appt) {
        return jdbc.queryForObject("SELECT id FROM checkins WHERE appointment_id = ?", Long.class, appt);
    }

    private void conclude(TestClient staff, long appt, String diagnosis, String history) {
        staff.post("/api/staff/appointments/" + appt + "/record", body("diagnosis", diagnosis, "advice", "Nghỉ ngơi",
                "medicalHistory", history, "doctorName", "BS An")).expectStatus(201);
    }

    /** Lần khám bác sĩ kết luận thẳng sau khi gọi vào khám, không qua điều trị. */
    private long directVisit(TestClient staff, String patientId, String diagnosis, String history) {
        long appt = todayAppointment(patientId);
        checkIn(staff, appt).expectStatus(200);
        callIn(staff, appt);
        conclude(staff, appt, diagnosis, history);
        return appt;
    }

    /** Lần khám đủ quy trình: chỉ định, kỹ thuật viên báo cáo, bác sĩ kết luận. */
    private long treatedVisit(TestClient staff, String patientId) {
        long appt = todayAppointment(patientId);
        checkIn(staff, appt).expectStatus(200);
        callIn(staff, appt);
        orderTreatment(staff, appt);
        long checkinId = checkinIdOf(appt);
        TestClient ktv = loginAs(users.findById(technicianId()).orElseThrow());
        String status = jdbc.queryForObject("SELECT status FROM checkins WHERE id = ?", String.class, checkinId);
        if (!"IN_ROOM".equals(status)) ktv.post("/api/staff/treatment/" + checkinId + "/seat", body()).expectStatus(200);
        ktv.post("/api/staff/treatment/" + checkinId + "/report", body("acupuncture", "Phong trì", "note", "Bệnh nhân dễ chịu"))
                .expectStatus(200);
        conclude(staff, appt, "Đau thắt lưng", null);
        return appt;
    }

    private JsonNode summary(TestClient user, String patientId) {
        return user.get("/api/me/patients/" + patientId + "/summary").expectStatus(200).json();
    }

    @Test
    @DisplayName("chủ tài khoản xem được tổng hợp hồ sơ của mình, lần khám mới nhất trước, không lộ lịch sử sửa và người nhập")
    void xemHoSoCuaMinh() {
        var staff = clinicStaff();
        var user = client().registerUser();
        String pid = user.selfPatientId();
        long first = directVisit(staff, pid, "Cảm cúm", "Cao huyết áp");
        jdbc.update("UPDATE medical_records SET visit_date = DATE_SUB(visit_date, INTERVAL 10 DAY) WHERE appointment_id = ?", first);
        directVisit(staff, pid, "Đau vai gáy", "Tiểu đường");

        JsonNode s = summary(user, pid);
        assertThat(s.get("patient").get("id").asString()).isEqualTo(pid);
        JsonNode visits = s.get("visits");
        assertThat(visits.size()).isEqualTo(2);
        assertThat(visits.get(0).get("diagnosis").stringValue()).isEqualTo("Đau vai gáy");
        assertThat(visits.get(0).get("visitDate").stringValue()).isGreaterThan(visits.get(1).get("visitDate").stringValue());
        assertThat(s.get("medicalHistory").stringValue()).isEqualTo(visits.get(0).get("medicalHistory").stringValue());
        for (JsonNode v : visits) {
            assertThat(v.has("editHistory")).isFalse();
            assertThat(v.has("recordedByName")).isFalse();
            assertThat(v.get("checkin").has("doctorId")).isFalse();
            assertThat(v.get("checkin").has("technicianId")).isFalse();
        }
    }

    @Test
    @DisplayName("chủ tài khoản xem được hồ sơ người thân trong tài khoản")
    void xemHoSoNguoiThan() {
        var user = client().registerUser();
        String relative = user.post("/api/me/patients", body("fullName", "Lê Thị Mẹ", "birthYear", 1945, "gender", "NU", "relationship", "KHAC"))
                .expectStatus(201).json().get("patient").get("id").asString();
        directVisit(clinicStaff(), relative, "Mất ngủ", null);
        JsonNode s = summary(user, relative);
        assertThat(s.get("patient").get("fullName").stringValue()).isEqualTo("Lê Thị Mẹ");
        assertThat(s.get("visits").size()).isEqualTo(1);
    }

    @Test
    @DisplayName("tài khoản khác mở hồ sơ không phải của mình thì 404")
    void taiKhoanKhacBi404() {
        var owner = client().registerUser();
        var other = client().registerUser("0911000002", "Trần Văn B");
        JsonNode err = other.get("/api/me/patients/" + owner.selfPatientId() + "/summary").expectStatus(404).json().get("error");
        assertThat(err.get("message").stringValue()).isEqualTo("Không tìm thấy hồ sơ khám.");
    }

    @Test
    @DisplayName("chưa đăng nhập thì 401")
    void chuaDangNhap401() {
        var owner = client().registerUser();
        client().get("/api/me/patients/" + owner.selfPatientId() + "/summary").expectStatus(401);
    }

    @Test
    @DisplayName("nhân viên không dùng được đường dẫn của bệnh nhân")
    void nhanVienBiChan() {
        var owner = client().registerUser();
        clinicStaff().get("/api/me/patients/" + owner.selfPatientId() + "/summary").expectStatus(403);
    }

    @Test
    @DisplayName("hồ sơ chưa có lần khám nào: danh sách rỗng, chưa có tiền sử")
    void chuaCoLanKham() {
        var user = client().registerUser();
        JsonNode s = summary(user, user.selfPatientId());
        assertThat(s.get("visits").size()).isZero();
        assertThat(s.get("medicalHistory").isNull()).isTrue();
    }

    @Test
    @DisplayName("lần khám kết luận thẳng không qua điều trị: có lượt tiếp nhận, phần điều trị để trống")
    void ketLuanThangKhongDieuTri() {
        var user = client().registerUser();
        directVisit(clinicStaff(), user.selfPatientId(), "Cảm cúm", null);
        JsonNode checkin = summary(user, user.selfPatientId()).get("visits").get(0).get("checkin");
        assertThat(checkin.isNull()).isFalse();
        assertThat(checkin.get("checkInTime").isNull()).isFalse();
        assertThat(checkin.get("reportNote").isNull()).isTrue();
        assertThat(checkin.get("treatedAt").isNull()).isTrue();
    }

    @Test
    @DisplayName("lần khám có điều trị: có khám lâm sàng, chỉ định và báo cáo của kỹ thuật viên")
    void coDieuTri() {
        var user = client().registerUser();
        treatedVisit(clinicStaff(), user.selfPatientId());
        JsonNode checkin = summary(user, user.selfPatientId()).get("visits").get(0).get("checkin");
        assertThat(checkin.get("symptoms").stringValue()).isEqualTo("Đau lưng");
        assertThat(checkin.get("prelimPulse").stringValue()).isEqualTo("78");
        assertThat(checkin.get("prelimDiagnosis").stringValue()).isEqualTo("Đau thắt lưng");
        assertThat(checkin.get("treatmentKinds").get(0).stringValue()).isEqualTo("CHAM_CUU");
        assertThat(checkin.get("treatmentOrder").stringValue()).isEqualTo("Châm vùng thắt lưng");
        assertThat(checkin.get("reportAcupuncture").stringValue()).isEqualTo("Phong trì");
        assertThat(checkin.get("reportNote").stringValue()).isEqualTo("Bệnh nhân dễ chịu");
        assertThat(checkin.get("treatedAt").isNull()).isFalse();
    }

    @Test
    @DisplayName("lượt đang khám chưa có kết luận thì không hiện")
    void luotDangKhamKhongHien() {
        var staff = clinicStaff();
        var user = client().registerUser();
        long appt = todayAppointment(user.selfPatientId());
        checkIn(staff, appt).expectStatus(200);
        callIn(staff, appt);
        assertThat(summary(user, user.selfPatientId()).get("visits").size()).isZero();
    }

    @Test
    @DisplayName("bệnh án cũ không gắn lượt check-in vẫn hiện, phần tiếp nhận để trống")
    void benhAnKhongCoCheckin() {
        var user = client().registerUser();
        directVisit(clinicStaff(), user.selfPatientId(), "Cảm cúm", null);
        jdbc.update("UPDATE medical_records SET checkin_id = NULL");
        JsonNode visit = summary(user, user.selfPatientId()).get("visits").get(0);
        assertThat(visit.get("diagnosis").stringValue()).isEqualTo("Cảm cúm");
        assertThat(visit.get("checkin").isNull()).isTrue();
    }

    @Test
    @DisplayName("mã hồ sơ không phải số: cùng mã lỗi với trang hồ sơ hiện có")
    void idKhongHopLe() {
        var user = client().registerUser();
        int existing = user.get("/api/me/patients/abc").status();
        assertThat(user.get("/api/me/patients/abc/summary").status()).isEqualTo(existing);
    }
}
