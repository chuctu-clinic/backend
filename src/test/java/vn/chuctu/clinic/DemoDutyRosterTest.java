package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.common.VnTime;
import vn.chuctu.clinic.duty.Shift;
import vn.chuctu.clinic.seed.DemoClinic;

/** Dữ liệu demo có sẵn lịch trực: tuần trước và tuần này đủ người, tuần sau để trống, ca hiện tại không chứa hết bác sĩ/KTV. */
class DemoDutyRosterTest extends IntegrationTest {

    @Autowired DemoClinic demoClinic;

    private List<Long> usersOnShift(LocalDate day, Shift shift, String role) {
        return jdbc.queryForList("SELECT s.user_id FROM duty_shifts s JOIN users u ON u.id = s.user_id "
                + "WHERE s.duty_date = ? AND s.shift = ? AND u.role = ?", Long.class, day, shift.name(), role);
    }

    @Test
    @DisplayName("[java] seed demo điền lịch trực tuần trước và tuần này, tuần sau để trống")
    void seed_demo_dien_lich_truc() {
        User d1 = createUser("DOCTOR");
        User t1 = createUser("TECHNICIAN");
        // Bác sĩ và KTV thứ hai do demo tự tạo (như khi chạy profile demo)
        seeder.seedExtraDutyStaff();
        seeder.seedExtraDutyStaff();
        Instant at = VnTime.slotInstant(VnTime.today(Instant.now()), "09:00");
        clock.set(at);
        businessClock.set(at);
        User receptionist = users.findAll().stream().filter(u -> "RECEPTIONIST".equals(u.getRole())).findFirst().orElseThrow();

        demoClinic.seed(receptionist);

        LocalDate today = VnTime.today(at);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE role='DOCTOR' AND is_active=1", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE role='TECHNICIAN' AND is_active=1", Integer.class))
                .isEqualTo(2);
        LocalDate thisWeek = Shift.weekStart(today);
        for (int i = -7; i < 7; i++) {
            LocalDate day = thisWeek.plusDays(i);
            for (Shift shift : Shift.values()) {
                assertThat(usersOnShift(day, shift, "DOCTOR")).as("bác sĩ %s %s", day, shift).isNotEmpty();
                assertThat(usersOnShift(day, shift, "TECHNICIAN")).as("KTV %s %s", day, shift).isNotEmpty();
                assertThat(usersOnShift(day, shift, "RECEPTIONIST")).as("tiếp tân %s %s", day, shift).hasSize(1);
            }
        }
        Integer next = jdbc.queryForObject("SELECT COUNT(*) FROM duty_shifts WHERE duty_date >= ?", Integer.class,
                thisWeek.plusDays(7));
        assertThat(next).isZero();

        for (String role : List.of("DOCTOR", "TECHNICIAN")) {
            List<Long> all = jdbc.queryForList("SELECT id FROM users WHERE role = ? AND is_active = 1", Long.class, role);
            assertThat(all.size()).isGreaterThanOrEqualTo(2);
            assertThat(usersOnShift(today, Shift.MORNING, role).containsAll(all)).as("ca hiện tại không đủ mọi " + role).isFalse();
        }
    }
}
