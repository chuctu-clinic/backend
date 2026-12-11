package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.common.VnTime;
import vn.chuctu.clinic.queue.QueueService;

/** Một hàng chờ khám chung: lễ tân check-in không chọn bác sĩ, bác sĩ nào gọi thì người đó khám. */
class DoctorQueueTest extends IntegrationTest {

    @org.springframework.beans.factory.annotation.Autowired
    QueueService queue;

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

    @Test
    @DisplayName("check-in không ghi bác sĩ, bệnh nhân vào hàng chờ khám chung")
    void checkInChuaCoBacSi() {
        long p = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, p).expectStatus(200);
        assertThat(statusOf(p)).isEqualTo("WAITING");
        assertThat(doctorOf(p)).isNull();
    }

    @Test
    @DisplayName("hai bác sĩ lần lượt gọi tiếp: mỗi người nhận người đầu hàng chung, bác sĩ gọi thành bác sĩ khám")
    void haiBacSiGoiHangChung() {
        long p1 = todayAppointmentInDb("Người thứ nhất");
        long p2 = todayAppointmentInDb("Người thứ hai");
        checkIn(reception, p1).expectStatus(200);
        checkIn(reception, p2).expectStatus(200);
        assertThat(calledId(doctorB)).isEqualTo(String.valueOf(checkinId(p1)));
        assertThat(calledId(doctorA)).isEqualTo(String.valueOf(checkinId(p2)));
        assertThat(doctorOf(p1)).isEqualTo(doctorBId);
        assertThat(doctorOf(p2)).isEqualTo(doctorId());
        doctorA.post("/api/staff/exam/call-next", body()).expectStatus(409);
    }

    @Test
    @DisplayName("bác sĩ gọi đúng một người bất kỳ trong hàng chung")
    void goiMotNguoiBatKy() {
        long p1 = todayAppointmentInDb("Người thứ nhất");
        long p2 = todayAppointmentInDb("Người thứ hai");
        checkIn(reception, p1).expectStatus(200);
        checkIn(reception, p2).expectStatus(200);
        callIn(doctorB, p2);
        assertThat(doctorOf(p2)).isEqualTo(doctorBId);
        assertThat(statusOf(p1)).isEqualTo("WAITING");
    }

    @Test
    @DisplayName("bác sĩ đã gọi mới khám tiếp được; bác sĩ khác không chỉ định thay")
    void bacSiKhacKhongLamThay() {
        long p = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, p).expectStatus(200);
        callIn(doctorA, p);
        doctorB.post("/api/staff/exam/" + checkinId(p) + "/undo-call", body()).expectStatus(403);
        orderTreatment(doctorA, p);
    }

    @Test
    @DisplayName("hoàn tác gọi khám: bệnh nhân về hàng chung, bỏ bác sĩ đã gọi, bác sĩ khác gọi lại được")
    void hoanTacVeHangChung() {
        long p = todayAppointmentInDb("Bệnh nhân A");
        checkIn(reception, p).expectStatus(200);
        callIn(doctorA, p);
        doctorA.post("/api/staff/exam/" + checkinId(p) + "/undo-call", body()).expectStatus(200);
        assertThat(statusOf(p)).isEqualTo("WAITING");
        assertThat(doctorOf(p)).isNull();
        assertThat(calledId(doctorB)).isEqualTo(String.valueOf(checkinId(p)));
    }

    @Test
    @DisplayName("[java] hai bác sĩ gọi cùng một người đồng thời: chỉ một người nhận, dữ liệu khớp")
    void haiBacSiGoiDongThoi() throws Exception {
        User a = users.findById(doctorId()).orElseThrow();
        User b = users.findById(doctorBId).orElseThrow();
        for (int round = 0; round < 10; round++) {
            long appt = todayAppointmentInDb("Người " + round);
            checkIn(reception, appt).expectStatus(200);
            long checkin = checkinId(appt);
            var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
            var gate = new java.util.concurrent.CountDownLatch(1);
            List<java.util.concurrent.Future<Boolean>> futures = List.of(a, b).stream().map(d -> pool.submit(() -> {
                gate.await();
                try {
                    queue.call(d, checkin, Instant.now());
                    return true;
                } catch (RuntimeException e) {
                    return false;
                }
            })).toList();
            gate.countDown();
            List<Boolean> results = new java.util.ArrayList<>();
            for (var f : futures) results.add(f.get());
            pool.shutdown();
            assertThat(results.stream().filter(r -> r).count()).as("vòng " + round).isEqualTo(1);
            long expected = results.get(0) ? a.getId() : b.getId();
            assertThat(doctorOf(appt)).isEqualTo(expected);
            assertThat(statusOf(appt)).isEqualTo("EXAMINING");
        }
    }
}
