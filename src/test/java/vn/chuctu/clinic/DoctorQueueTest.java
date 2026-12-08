package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.common.VnTime;

/** Mỗi bác sĩ một hàng chờ khám: chỉ gọi được bệnh nhân lễ tân giao cho mình; lễ tân chuyển bác sĩ khi bệnh nhân còn chờ. */
class DoctorQueueTest extends IntegrationTest {

    private TestClient reception;
    private TestClient doctorA;
    private long doctorBId;
    private TestClient doctorB;

    @BeforeEach
    void setUp() {
        Instant nine = VnTime.slotInstant(VnTime.today(Instant.now()), "09:00");
        clock.set(nine);
        businessClock.set(nine);
        reception = client().staff();
        doctorA = loginAs(users.findById(doctorId()).orElseThrow());
        User b = createUser("DOCTOR");
        jdbc.update("UPDATE users SET full_name = 'Trần Văn Bình' WHERE id = ?", b.getId());
        doctorBId = b.getId();
        doctorB = loginAs(users.findById(doctorBId).orElseThrow());
    }

    private long checkinId(long appt) {
        return jdbc.queryForObject("SELECT id FROM checkins WHERE appointment_id = ?", Long.class, appt);
    }

    private Long doctorOf(long appt) {
        return jdbc.queryForObject("SELECT doctor_id FROM checkins WHERE appointment_id = ?", Long.class, appt);
    }

    private String statusOf(long appt) {
        return jdbc.queryForObject("SELECT status FROM checkins WHERE appointment_id = ?", String.class, appt);
    }

    private String calledId(TestClient doctor) {
        return doctor.post("/api/staff/exam/call-next", body()).expectStatus(200).json().get("calledId").stringValue();
    }

    private TestClient.Result transfer(TestClient staff, long appt, long toDoctor) {
        return staff.post("/api/staff/checkins/" + checkinId(appt) + "/doctor", body("doctorId", String.valueOf(toDoctor)));
    }

    @Test
    @DisplayName("bác sĩ gọi tiếp chỉ lấy bệnh nhân được giao cho mình")
    void goiTiepChiLayNguoiCuaMinh() {
        long p1 = todayAppointmentInDb("Người của bác sĩ Bình");
        long p2 = todayAppointmentInDb("Người của bác sĩ A");
        checkIn(reception, p1, doctorBId).expectStatus(200);
        checkIn(reception, p2).expectStatus(200);
        assertThat(calledId(doctorA)).isEqualTo(String.valueOf(checkinId(p2)));
        assertThat(statusOf(p1)).isEqualTo("WAITING");
    }

    @Test
    @DisplayName("hàng của mình không còn ai thì báo hàng chờ trống dù bác sĩ khác còn người chờ")
    void hangCuaMinhRongThiQueueEmpty() {
        long p1 = todayAppointmentInDb("Người của bác sĩ Bình");
        checkIn(reception, p1, doctorBId).expectStatus(200);
        var res = doctorA.post("/api/staff/exam/call-next", body()).expectStatus(409);
        assertThat(res.json().get("error").get("code").stringValue()).isEqualTo("QUEUE_EMPTY");
    }

    @Test
    @DisplayName("bác sĩ không gọi được bệnh nhân của bác sĩ khác")
    void khongGoiDuocNguoiCuaBacSiKhac() {
        long p1 = todayAppointmentInDb("Người của bác sĩ Bình");
        checkIn(reception, p1, doctorBId).expectStatus(200);
        var res = doctorA.post("/api/staff/exam/" + checkinId(p1) + "/call", body()).expectStatus(403);
        assertThat(res.json().get("error").get("message").stringValue()).isEqualTo("Bệnh nhân này do bác sĩ Trần Văn Bình khám.");
        assertThat(statusOf(p1)).isEqualTo("WAITING");
    }

    @Test
    @DisplayName("quản trị viên gọi khám thay, bác sĩ được giao vẫn giữ nguyên và làm tiếp được")
    void adminGoiThayGiuBacSi() {
        long p = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, p).expectStatus(200);
        clinicStaff().post("/api/staff/exam/" + checkinId(p) + "/call", body()).expectStatus(200);
        assertThat(doctorOf(p)).isEqualTo(doctorId());
        orderTreatment(doctorA, p);
    }

    @Test
    @DisplayName("hoàn tác gọi khám: bệnh nhân về hàng chờ của đúng bác sĩ được giao")
    void hoanTacGoiGiuBacSi() {
        long p = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, p).expectStatus(200);
        callIn(doctorA, p);
        doctorA.post("/api/staff/exam/" + checkinId(p) + "/undo-call", body()).expectStatus(200);
        assertThat(statusOf(p)).isEqualTo("WAITING");
        assertThat(doctorOf(p)).isEqualTo(doctorId());
        assertThat(calledId(doctorA)).isEqualTo(String.valueOf(checkinId(p)));
    }

    @Test
    @DisplayName("lượt cũ chưa có bác sĩ không vào hàng của bác sĩ nào; quản trị viên gọi thì nhận luôn")
    void dongCuChuaCoBacSi() {
        long p = todayAppointmentInDb("Bệnh nhân cũ");
        checkIn(reception, p).expectStatus(200);
        jdbc.update("UPDATE checkins SET doctor_id = NULL WHERE appointment_id = ?", p);
        doctorA.post("/api/staff/exam/call-next", body()).expectStatus(409);
        clinicStaff().post("/api/staff/exam/" + checkinId(p) + "/call", body()).expectStatus(200);
        Long adminId = jdbc.queryForObject("SELECT id FROM users WHERE role = 'ADMIN' LIMIT 1", Long.class);
        assertThat(doctorOf(p)).isEqualTo(adminId);
    }

    @Test
    @DisplayName("lễ tân chuyển bệnh nhân sang bác sĩ khác, vị trí trong hàng theo giờ check-in giữ nguyên")
    void chuyenBacSi() {
        long p1 = todayAppointmentInDb("Người của bác sĩ Bình");
        long p2 = todayAppointmentInDb("Người chuyển sang");
        checkIn(reception, p1, doctorBId).expectStatus(200);
        checkIn(reception, p2).expectStatus(200);
        // p2 check-in sớm hơn p1 thì sau khi chuyển vẫn đứng trước p1 trong hàng của bác sĩ Bình
        jdbc.update("UPDATE checkins SET check_in_time = TIMESTAMPADD(MINUTE, -5, check_in_time) WHERE appointment_id = ?", p2);
        transfer(reception, p2, doctorBId).expectStatus(200);
        assertThat(doctorOf(p2)).isEqualTo(doctorBId);
        assertThat(calledId(doctorB)).isEqualTo(String.valueOf(checkinId(p2)));
        assertThat(calledId(doctorB)).isEqualTo(String.valueOf(checkinId(p1)));
    }

    @Test
    @DisplayName("bệnh nhân đã được gọi vào khám thì không chuyển bác sĩ được")
    void chuyenKhiDaGoi() {
        long p = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, p).expectStatus(200);
        callIn(doctorA, p);
        var res = transfer(reception, p, doctorBId).expectStatus(409);
        assertThat(res.json().get("error").get("code").stringValue()).isEqualTo("NOT_WAITING");
        assertThat(res.json().get("error").get("message").stringValue()).isEqualTo("Bệnh nhân đã được gọi vào khám nên không chuyển bác sĩ được.");
        assertThat(doctorOf(p)).isEqualTo(doctorId());
    }

    @Test
    @DisplayName("bác sĩ không tự chuyển bệnh nhân sang bác sĩ khác")
    void bacSiKhongChuyenDuoc() {
        long p = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, p).expectStatus(200);
        transfer(doctorA, p, doctorBId).expectStatus(403);
        assertThat(doctorOf(p)).isEqualTo(doctorId());
    }

    @Test
    @DisplayName("bác sĩ được giao bị khoá: lễ tân chuyển được sang bác sĩ khác, không chuyển về người bị khoá")
    void chuyenKhoiBacSiBiKhoa() {
        long p = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, p).expectStatus(200);
        jdbc.update("UPDATE users SET is_active = 0 WHERE id = ?", doctorId());
        transfer(reception, p, doctorBId).expectStatus(200);
        var res = transfer(reception, p, doctorId()).expectStatus(400);
        assertThat(res.json().get("error").get("fields").get("doctorId").stringValue()).isEqualTo("Bác sĩ này không còn nhận bệnh nhân.");
        assertThat(doctorOf(p)).isEqualTo(doctorBId);
    }
}
