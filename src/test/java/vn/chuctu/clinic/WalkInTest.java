package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import vn.chuctu.clinic.common.VnTime;

/** Tiếp nhận tại quầy: tạo phiếu hôm nay ở khung còn chỗ gần nhất rồi check-in ngay (POST /api/staff/appointments/walk-in). */
class WalkInTest extends IntegrationTest {

    private static final String URL = "/api/staff/appointments/walk-in";

    private TestClient staff;
    private int seq;

    private static LocalDate todayVn() {
        return VnTime.today(Instant.now());
    }

    private static Instant at(String hhmm) {
        return VnTime.slotInstant(todayVn(), hhmm);
    }

    @BeforeEach
    void setUp() {
        staff = client().staff();
        clinicStaff().put("/api/staff/queue/auto-invite", body("enabled", false)).expectStatus(200);
    }

    private void now(String hhmm) {
        clock.set(at(hhmm));
        businessClock.set(at(hhmm));
    }

    private String newPatient() {
        seq++;
        return staff.post("/api/staff/patients", body("fullName", "Khách đến thẳng " + seq, "dob", "1960-01-01", "gender", "NU", "address", "Hà Nội", "phone", "09155550" + String.format("%02d", seq)))
                .expectStatus(201).json().get("patient").get("id").stringValue();
    }

    private void fillSlot(String start) {
        jdbc.update("INSERT INTO slot_counters (slot_date, start_time, `count`) VALUES (?, ?, 6) ON DUPLICATE KEY UPDATE `count` = 6",
                todayVn(), start);
    }

    private int slotCount(String start) {
        return jdbc.queryForList("SELECT `count` FROM slot_counters WHERE slot_date = ? AND start_time = ?", Integer.class, todayVn(), start)
                .stream().findFirst().orElse(0);
    }

    private int appointmentCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM appointments", Integer.class);
    }

    private JsonNode walkIn(String patientId) {
        return staff.post(URL, body("patientId", patientId, "serviceType", "CHUA_RO", "doctorId", String.valueOf(doctorId()))).expectStatus(201).json().get("appointment");
    }

    @Test
    @DisplayName("tại quầy: phiếu vào khung đang diễn ra, check-in ngay, xếp nhóm thường")
    void khungDangDienRa() {
        now("10:20");
        JsonNode appt = walkIn(newPatient());
        assertThat(appt.get("slotDate").stringValue()).isEqualTo(todayVn().toString());
        assertThat(appt.get("slotStart").stringValue()).isEqualTo("10:00");
        assertThat(appt.get("status").stringValue()).isEqualTo("CHECKED_IN");
        String source = jdbc.queryForObject("SELECT source FROM appointments WHERE ticket_code = ?", String.class, appt.get("ticketCode").stringValue());
        assertThat(source).isEqualTo("COUNTER");
        assertThat(jdbc.queryForObject("SELECT priority_group FROM checkins", String.class)).isEqualTo("NORMAL");
        assertThat(slotCount("10:00")).isEqualTo(1);
    }

    @Test
    @DisplayName("tại quầy: khung đang diễn ra đã đủ chỗ thì chuyển sang khung kế còn chỗ")
    void chuyenKhungKeKhiDay() {
        now("10:20");
        fillSlot("10:00");
        JsonNode appt = walkIn(newPatient());
        assertThat(appt.get("slotStart").stringValue()).isEqualTo("11:00");
        assertThat(appt.get("status").stringValue()).isEqualTo("CHECKED_IN");
        assertThat(slotCount("10:00")).isEqualTo(6);
    }

    @Test
    @DisplayName("tại quầy: giờ nghỉ trưa chọn khung đầu buổi chiều")
    void nghiTruaChonKhungChieu() {
        now("12:15");
        assertThat(walkIn(newPatient()).get("slotStart").stringValue()).isEqualTo("13:00");
    }

    @Test
    @DisplayName("tại quầy: hết chỗ cả ngày thì báo và không tạo phiếu")
    void hetChoCaNgay() {
        now("15:10");
        fillSlot("15:00");
        fillSlot("16:00");
        String patientId = newPatient();
        int before = appointmentCount();
        JsonNode error = staff.post(URL, body("patientId", patientId, "serviceType", "CHUA_RO", "doctorId", String.valueOf(doctorId()))).expectStatus(409).json().get("error");
        assertThat(error.get("code").stringValue()).isEqualTo("NO_SLOT_TODAY");
        assertThat(error.get("message").stringValue()).isEqualTo("Hôm nay đã hết chỗ khám. Cô chú hẹn bệnh nhân ngày khác.");
        assertThat(appointmentCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("tại quầy: ngoài giờ nhận bệnh thì không tạo phiếu")
    void ngoaiGioKhongTaoPhieu() {
        now("16:45");
        String patientId = newPatient();
        int before = appointmentCount();
        JsonNode error = staff.post(URL, body("patientId", patientId, "serviceType", "CHUA_RO", "doctorId", String.valueOf(doctorId()))).expectStatus(409).json().get("error");
        assertThat(error.get("code").stringValue()).isEqualTo("CLOSED");
        assertThat(appointmentCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("tại quầy: bệnh nhân đã có phiếu hôm nay thì báo, không giữ thêm chỗ")
    void daCoPhieuHomNay() {
        now("10:20");
        String patientId = newPatient();
        walkIn(patientId);
        JsonNode error = staff.post(URL, body("patientId", patientId, "serviceType", "CHUA_RO", "doctorId", String.valueOf(doctorId()))).expectStatus(409).json().get("error");
        assertThat(error.get("code").stringValue()).isEqualTo("ALREADY_BOOKED");
        // Câu hướng dẫn cho tiếp tân, không phải câu "xem lại mục Phiếu khám bệnh" của trang bệnh nhân
        assertThat(error.get("message").stringValue())
                .isEqualTo("Bệnh nhân này đã có phiếu khám hôm nay. Cô chú tìm phiếu trong lịch trong ngày rồi bấm Check-in.");
        assertThat(slotCount("10:00")).isEqualTo(1);
        assertThat(appointmentCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("tại quầy: hồ sơ bị khoá thì không tạo phiếu")
    void hoSoBiKhoa() {
        now("10:20");
        String patientId = newPatient();
        clinicStaff().post("/api/admin/patients/" + patientId + "/lock", body()).expectStatus(200);
        staff.post(URL, body("patientId", patientId, "serviceType", "CHUA_RO", "doctorId", String.valueOf(doctorId()))).expectStatus(403);
        assertThat(appointmentCount()).isZero();
    }

    @Test
    @DisplayName("tại quầy: thiếu nội dung khám thì báo lỗi ở ô nội dung khám")
    void thieuNoiDungKham() {
        now("10:20");
        JsonNode error = staff.post(URL, body("patientId", newPatient())).expectStatus(400).json().get("error");
        assertThat(error.get("code").stringValue()).isEqualTo("VALIDATION");
        assertThat(error.get("fields").get("serviceType").stringValue()).isEqualTo("Cô chú vui lòng chọn nội dung khám.");
    }

    @Test
    @DisplayName("tại quầy: tài khoản bệnh nhân không gọi được")
    void nguoiDungKhongDuocGoi() {
        now("10:20");
        String patientId = newPatient();
        loginAs(createUser("USER")).post(URL, body("patientId", patientId, "serviceType", "CHUA_RO", "doctorId", String.valueOf(doctorId()))).expectStatus(403);
    }
}
