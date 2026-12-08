package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Lễ tân bắt buộc chọn bác sĩ khám khi check-in, ở cả ba lối vào. */
class AssignDoctorTest extends IntegrationTest {

    private TestClient reception;

    @BeforeEach
    void setUp() {
        reception = client().staff();
        // 09:00 hôm nay giờ Việt Nam: trong giờ nhận bệnh, khung chiều còn chỗ
        java.time.Instant nine = vn.chuctu.clinic.common.VnTime.slotInstant(vn.chuctu.clinic.common.VnTime.today(java.time.Instant.now()), "09:00");
        clock.set(nine);
        businessClock.set(nine);
    }

    private String apptStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM appointments WHERE id = ?", String.class, id);
    }

    private Long checkinDoctor(long appointmentId) {
        return jdbc.queryForObject("SELECT doctor_id FROM checkins WHERE appointment_id = ?", Long.class, appointmentId);
    }

    private int appointmentCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM appointments", Integer.class);
    }

    private static String field(TestClient.Result res, String name) {
        JsonNode fields = res.json().get("error").get("fields");
        return fields == null || fields.get(name) == null ? null : fields.get(name).stringValue();
    }

    private String newPatient() {
        return reception.post("/api/staff/patients", body("fullName", "Khách đến thẳng", "dob", "1960-01-01", "gender", "NU", "address", "Hà Nội",
                "phone", "0915555001")).expectStatus(201).json().get("patient").get("id").stringValue();
    }

    @Test
    @DisplayName("check-in không chọn bác sĩ thì báo lỗi, phiếu vẫn Chưa đến")
    void checkInThieuBacSi() {
        long appt = todayAppointmentInDb("Bệnh nhân A");
        var res = reception.post("/api/staff/appointments/" + appt + "/checkin", body()).expectStatus(400);
        assertThat(field(res, "doctorId")).isEqualTo("Vui lòng chọn bác sĩ khám.");
        assertThat(apptStatus(appt)).isEqualTo("BOOKED");
    }

    @Test
    @DisplayName("check-in giao cho người không phải bác sĩ hoặc bác sĩ bị khoá thì báo lỗi")
    void checkInBacSiKhongHopLe() {
        long appt = todayAppointmentInDb("Bệnh nhân A");
        var res = checkIn(reception, appt, technicianId()).expectStatus(400);
        assertThat(field(res, "doctorId")).isEqualTo("Bác sĩ này không còn nhận bệnh nhân.");
        long locked = createUser("DOCTOR").getId();
        jdbc.update("UPDATE users SET is_active = 0 WHERE id = ?", locked);
        res = checkIn(reception, appt, locked).expectStatus(400);
        assertThat(field(res, "doctorId")).isEqualTo("Bác sĩ này không còn nhận bệnh nhân.");
        assertThat(apptStatus(appt)).isEqualTo("BOOKED");
    }

    @Test
    @DisplayName("check-in ghi bác sĩ được giao, bệnh nhân vào hàng chờ khám")
    void checkInGhiBacSi() {
        long appt = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, appt).expectStatus(200);
        assertThat(checkinDoctor(appt)).isEqualTo(doctorId());
        assertThat(jdbc.queryForObject("SELECT status FROM checkins WHERE appointment_id = ?", String.class, appt)).isEqualTo("WAITING");
    }

    @Test
    @DisplayName("tiếp nhận tại quầy hoặc đặt hộ rồi check-in ngay với bác sĩ sai thì không tạo phiếu thừa")
    void bacSiSaiKhongTaoPhieu() {
        String patientId = newPatient();
        int before = appointmentCount();
        var res = reception.post("/api/staff/appointments/walk-in", body("patientId", patientId, "serviceType", "CHAM_CUU")).expectStatus(400);
        assertThat(field(res, "doctorId")).isEqualTo("Vui lòng chọn bác sĩ khám.");
        res = reception.post("/api/staff/appointments/walk-in", body("patientId", patientId, "serviceType", "CHAM_CUU",
                "doctorId", String.valueOf(technicianId()))).expectStatus(400);
        assertThat(field(res, "doctorId")).isEqualTo("Bác sĩ này không còn nhận bệnh nhân.");
        String today = vn.chuctu.clinic.common.VnTime.today(clock.instant()).toString();
        res = reception.post("/api/staff/appointments", body("patientId", patientId, "serviceType", "CHAM_CUU", "slotDate", today,
                "slotStart", "15:00", "checkInNow", true, "doctorId", String.valueOf(technicianId()))).expectStatus(400);
        assertThat(field(res, "doctorId")).isEqualTo("Bác sĩ này không còn nhận bệnh nhân.");
        assertThat(appointmentCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("tiếp nhận tại quầy ghi bác sĩ được giao")
    void walkInGhiBacSi() {
        String patientId = newPatient();
        JsonNode appt = reception.post("/api/staff/appointments/walk-in", body("patientId", patientId, "serviceType", "CHAM_CUU",
                "doctorId", String.valueOf(doctorId()))).expectStatus(201).json().get("appointment");
        assertThat(checkinDoctor(Long.parseLong(appt.get("id").stringValue()))).isEqualTo(doctorId());
    }
}
