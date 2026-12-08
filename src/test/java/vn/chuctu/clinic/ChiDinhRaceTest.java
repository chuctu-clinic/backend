package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.BookingTest.parallel;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.common.ApiException;
import vn.chuctu.clinic.common.VnTime;
import vn.chuctu.clinic.queue.QueueService;

/** Chuyển bác sĩ đúng lúc bác sĩ cũ gọi khám: chỉ một việc thành công, bác sĩ đang khám luôn là bác sĩ được giao. */
class ChiDinhRaceTest extends IntegrationTest {

    private static final int ROUNDS = 20;

    @Autowired QueueService queue;

    private static boolean ok(Runnable action) {
        try {
            action.run();
            return true;
        } catch (ApiException e) {
            return false;
        }
    }

    @Test
    @DisplayName("[java] gọi khám và chuyển bác sĩ đồng thời: đúng một việc thành công, dữ liệu khớp")
    void goiVaChuyenDongThoi() throws Exception {
        Instant nine = VnTime.slotInstant(VnTime.today(Instant.now()), "09:00");
        clock.set(nine);
        businessClock.set(nine);
        User a = users.findById(doctorId()).orElseThrow();
        User b = createUser("DOCTOR");
        TestClient reception = client().staff();
        for (int round = 0; round < ROUNDS; round++) {
            long appt = todayAppointmentInDb("Người " + round);
            checkIn(reception, appt).expectStatus(200);
            long checkin = jdbc.queryForObject("SELECT id FROM checkins WHERE appointment_id = ?", Long.class, appt);

            List<Boolean> results = parallel(2, i -> i == 0
                    ? ok(() -> queue.call(a, checkin, Instant.now()))
                    : ok(() -> queue.transferDoctor(checkin, b)));

            assertThat(results.stream().filter(r -> r).count()).as("vòng " + round).isEqualTo(1);
            var row = jdbc.queryForMap("SELECT status, doctor_id FROM checkins WHERE id = ?", checkin);
            if (results.get(0)) {
                assertThat(row.get("status")).isEqualTo("EXAMINING");
                assertThat(((Number) row.get("doctor_id")).longValue()).isEqualTo(a.getId());
            } else {
                assertThat(row.get("status")).isEqualTo("WAITING");
                assertThat(((Number) row.get("doctor_id")).longValue()).isEqualTo(b.getId());
            }
        }
    }
}
