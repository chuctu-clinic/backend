package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import vn.chuctu.clinic.common.VnTime;

/** Ca hiện tại đã xếp người thì chỉ chọn được người đang trực làm bác sĩ, kỹ thuật viên. */
class DutyFilterTest extends IntegrationTest {

    private static final String OFF_DOCTOR = "Bác sĩ này không trực ca hiện tại.";
    private static final String OFF_TECH = "Kỹ thuật viên này không trực ca hiện tại.";

    private TestClient reception;
    private LocalDate today;

    @BeforeEach
    void setUp() {
        today = VnTime.today(Instant.now());
        at("09:00");
        reception = client().staff();
    }

    private void at(String hhmm) {
        Instant t = VnTime.slotInstant(today, hhmm);
        clock.set(t);
        businessClock.set(t);
    }

    private void roster(String shift, long userId) {
        jdbc.update("INSERT INTO duty_shifts (duty_date, shift, user_id, created_at) VALUES (?, ?, ?, UTC_TIMESTAMP(3))", today, shift, userId);
    }

    private static String field(TestClient.Result res, String name) {
        JsonNode fields = res.json().get("error").get("fields");
        return fields == null || fields.get(name) == null ? null : fields.get(name).stringValue();
    }

    private int appointmentCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM appointments", Integer.class);
    }

    private long checkinId(long appt) {
        return jdbc.queryForObject("SELECT id FROM checkins WHERE appointment_id = ?", Long.class, appt);
    }

    private String newPatient() {
        return reception.post("/api/staff/patients", body("fullName", "Khách đến thẳng", "dob", "1960-01-01", "gender", "NU", "address", "Hà Nội",
                "phone", "0915555001")).expectStatus(201).json().get("patient").get("id").stringValue();
    }

    private TestClient.Result options(String role) {
        return reception.get("/api/staff/staff-options?role=" + role).expectStatus(200);
    }

    private TestClient.Result order(TestClient doctor, long appt, long technicianId) {
        return doctor.post("/api/staff/exam/" + checkinId(appt) + "/order", body("treatmentKinds", List.of("CHAM_CUU"), "symptoms", "Đau lưng",
                "pulse", "78", "bloodPressure", "130/80", "prelimDiagnosis", "Đau thắt lưng", "treatmentOrder", "Châm vùng thắt lưng",
                "technicianId", String.valueOf(technicianId)));
    }

    @Test
    @DisplayName("danh sách chỉ có người đang trực")
    void danhSachChiCoNguoiTruc() {
        roster("MORNING", doctorId());
        createUser("DOCTOR");
        JsonNode json = options("DOCTOR").json();
        assertThat(json.get("staff")).hasSize(1);
        assertThat(json.get("staff").get(0).get("id").stringValue()).isEqualTo(String.valueOf(doctorId()));
        assertThat(json.get("scheduled").asBoolean()).isTrue();
        assertThat(json.get("shift").stringValue()).isEqualTo("MORNING");
    }

    @Test
    @DisplayName("check-in, tiếp nhận tại quầy, đặt hộ giao bác sĩ ngoài ca thì bị chặn và không tạo phiếu")
    void checkInBacSiNgoaiCaBiChan() {
        long b = createUser("DOCTOR").getId();
        roster("MORNING", doctorId());
        long appt = todayAppointmentInDb("Bệnh nhân A");
        var res = checkIn(reception, appt, b).expectStatus(400);
        assertThat(field(res, "doctorId")).isEqualTo(OFF_DOCTOR);
        assertThat(jdbc.queryForObject("SELECT status FROM appointments WHERE id = ?", String.class, appt)).isEqualTo("BOOKED");
        checkIn(reception, appt, doctorId()).expectStatus(200);

        String patientId = newPatient();
        int before = appointmentCount();
        res = reception.post("/api/staff/appointments/walk-in", body("patientId", patientId, "serviceType", "CHAM_CUU",
                "doctorId", String.valueOf(b))).expectStatus(400);
        assertThat(field(res, "doctorId")).isEqualTo(OFF_DOCTOR);
        res = reception.post("/api/staff/appointments", body("patientId", patientId, "serviceType", "CHAM_CUU", "slotDate", today.toString(),
                "slotStart", "15:00", "checkInNow", true, "doctorId", String.valueOf(b))).expectStatus(400);
        assertThat(field(res, "doctorId")).isEqualTo(OFF_DOCTOR);
        assertThat(appointmentCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("chuyển sang bác sĩ ngoài ca thì bị chặn")
    void chuyenBacSiNgoaiCaBiChan() {
        long b = createUser("DOCTOR").getId();
        roster("MORNING", doctorId());
        long appt = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, appt).expectStatus(200);
        var res = reception.post("/api/staff/checkins/" + checkinId(appt) + "/doctor", body("doctorId", String.valueOf(b))).expectStatus(400);
        assertThat(field(res, "doctorId")).isEqualTo(OFF_DOCTOR);
    }

    @Test
    @DisplayName("chỉ định và chuyển kỹ thuật viên ngoài ca thì bị chặn")
    void chiDinhVaChuyenKtvNgoaiCaBiChan() {
        long c = createUser("TECHNICIAN").getId();
        roster("MORNING", technicianId());
        TestClient doctor = loginAs(users.findById(doctorId()).orElseThrow());
        long appt = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, appt).expectStatus(200);
        callIn(doctor, appt);
        var res = order(doctor, appt, c).expectStatus(400);
        assertThat(field(res, "technicianId")).isEqualTo(OFF_TECH);
        order(doctor, appt, technicianId()).expectStatus(200);
        res = doctor.post("/api/staff/exam/" + checkinId(appt) + "/technician", body("technicianId", String.valueOf(c))).expectStatus(400);
        assertThat(field(res, "technicianId")).isEqualTo(OFF_TECH);
    }

    @Test
    @DisplayName("ca chưa xếp kỹ thuật viên thì hiện tất cả")
    void caChuaXepThiHienTatCa() {
        roster("MORNING", doctorId());
        long extra = createUser("TECHNICIAN").getId();
        technicianId(); // kỹ thuật viên mặc định: tổng cộng hai người, ca chưa xếp ai
        JsonNode json = options("TECHNICIAN").json();
        assertThat(json.get("scheduled").asBoolean()).isFalse();
        assertThat(json.get("staff")).hasSize(2);
        TestClient doctor = loginAs(users.findById(doctorId()).orElseThrow());
        long appt = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, appt).expectStatus(200);
        callIn(doctor, appt);
        order(doctor, appt, extra).expectStatus(200);
    }

    @Test
    @DisplayName("ngoài giờ trực thì không lọc")
    void ngoaiGioKhongLoc() {
        roster("MORNING", doctorId());
        roster("MORNING", technicianId());
        long c = createUser("TECHNICIAN").getId();
        TestClient doctor = loginAs(users.findById(doctorId()).orElseThrow());
        long appt = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, appt).expectStatus(200);
        callIn(doctor, appt);
        at("16:45");
        JsonNode json = options("TECHNICIAN").json();
        assertThat(json.get("shift").isNull()).isTrue();
        assertThat(json.get("scheduled").asBoolean()).isFalse();
        assertThat(json.get("staff")).hasSize(2);
        order(doctor, appt, c).expectStatus(200);
    }

    @Test
    @DisplayName("12:00 là ca chiều")
    void muoiHaiGioLaCaChieu() {
        long a = doctorId();
        long b = createUser("DOCTOR").getId();
        roster("MORNING", a);
        roster("AFTERNOON", b);
        at("12:00");
        JsonNode json = options("DOCTOR").json();
        assertThat(json.get("shift").stringValue()).isEqualTo("AFTERNOON");
        assertThat(json.get("staff")).hasSize(1);
        assertThat(json.get("staff").get(0).get("id").stringValue()).isEqualTo(String.valueOf(b));
    }

    @Test
    @DisplayName("ca chỉ có người bị khoá coi như chưa xếp")
    void caChiCoNguoiBiKhoaCoiNhuChuaXep() {
        long a = doctorId();
        createUser("DOCTOR");
        roster("MORNING", a);
        jdbc.update("UPDATE users SET is_active = 0 WHERE id = ?", a);
        JsonNode json = options("DOCTOR").json();
        assertThat(json.get("scheduled").asBoolean()).isFalse();
        assertThat(json.get("staff")).hasSize(1);
    }

    @Test
    @DisplayName("gỡ khỏi ca vẫn gọi được bệnh nhân cũ")
    void goKhoiCaVanGoiDuocBenhNhanCu() {
        long a = doctorId();
        long b = createUser("DOCTOR").getId();
        roster("MORNING", a);
        long appt = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, appt).expectStatus(200);
        jdbc.update("DELETE FROM duty_shifts WHERE user_id = ?", a);
        roster("MORNING", b);
        assertThat(jdbc.queryForObject("SELECT doctor_id FROM checkins WHERE appointment_id = ?", Long.class, appt)).isEqualTo(a);
        TestClient doctor = loginAs(users.findById(a).orElseThrow());
        doctor.post("/api/staff/exam/" + checkinId(appt) + "/call", body()).expectStatus(200);
    }
}
