package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.chuctu.clinic.TestClient.body;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import vn.chuctu.clinic.common.VnTime;

/** Bác sĩ chỉ định kỹ thuật viên: chỉ kỹ thuật viên được giao (hoặc quản trị viên) mời vào ghế và lưu báo cáo; bác sĩ chuyển KTV. */
class TechnicianAssignTest extends IntegrationTest {

    private TestClient reception;
    private TestClient doctor;
    private TestClient ktv1;
    private TestClient ktv2;
    private long ktv2Id;

    @BeforeEach
    void setUp() {
        Instant nine = VnTime.slotInstant(VnTime.today(Instant.now()), "09:00");
        clock.set(nine);
        businessClock.set(nine);
        reception = client().staff();
        doctor = loginAs(users.findById(doctorId()).orElseThrow());
        jdbc.update("UPDATE users SET full_name = 'Phạm Thị Hoa' WHERE id = ?", technicianId());
        ktv1 = loginAs(users.findById(technicianId()).orElseThrow());
        ktv2Id = createUser("TECHNICIAN").getId();
        jdbc.update("UPDATE users SET full_name = 'Lê Thị Mai' WHERE id = ?", ktv2Id);
        ktv2 = loginAs(users.findById(ktv2Id).orElseThrow());
        autoInvite(false);
    }

    private void autoInvite(boolean enabled) {
        clinicStaff().put("/api/staff/queue/auto-invite", body("enabled", enabled)).expectStatus(200);
    }

    private long checkinId(long appt) {
        return jdbc.queryForObject("SELECT id FROM checkins WHERE appointment_id = ?", Long.class, appt);
    }

    private Map<String, Object> row(long appt) {
        return jdbc.queryForMap("SELECT status, seat_no, technician_id FROM checkins WHERE appointment_id = ?", appt);
    }

    private Long technicianOf(long appt) {
        Object v = row(appt).get("technician_id");
        return v == null ? null : ((Number) v).longValue();
    }

    private static Map<String, Object> order(Long technicianId) {
        Map<String, Object> b = new java.util.LinkedHashMap<>(body("treatmentKinds", List.of("CHAM_CUU"), "symptoms", "Đau lưng", "pulse", "78",
                "bloodPressure", "130/80", "prelimDiagnosis", "Đau thắt lưng", "treatmentOrder", "Châm vùng thắt lưng"));
        if (technicianId != null) b.put("technicianId", String.valueOf(technicianId));
        return b;
    }

    /** Bệnh nhân mới đã check-in và đang được bác sĩ khám sơ bộ. */
    private long examining(String name) {
        long appt = todayAppointmentInDb(name);
        checkIn(reception, appt).expectStatus(200);
        callIn(doctor, appt);
        return appt;
    }

    private TestClient.Result order(long appt, Long technicianId) {
        return doctor.post("/api/staff/exam/" + checkinId(appt) + "/order", order(technicianId));
    }

    private TestClient.Result report(TestClient who, long appt) {
        return who.post("/api/staff/treatment/" + checkinId(appt) + "/report", body("other", "Đã điều trị"));
    }

    private static String field(TestClient.Result res, String name) {
        JsonNode fields = res.json().get("error").get("fields");
        return fields == null || fields.get(name) == null ? null : fields.get(name).stringValue();
    }

    @Test
    @DisplayName("chỉ định không chọn kỹ thuật viên, hoặc chọn người không nhận bệnh nhân, thì báo lỗi")
    void chiDinhThieuKtv() {
        long appt = examining("Bệnh nhân A");
        assertThat(field(order(appt, null).expectStatus(400), "technicianId")).isEqualTo("Vui lòng chọn kỹ thuật viên.");
        assertThat(field(order(appt, doctorId()).expectStatus(400), "technicianId")).isEqualTo("Kỹ thuật viên này không còn nhận bệnh nhân.");
        jdbc.update("UPDATE users SET is_active = 0 WHERE id = ?", ktv2Id);
        assertThat(field(order(appt, ktv2Id).expectStatus(400), "technicianId")).isEqualTo("Kỹ thuật viên này không còn nhận bệnh nhân.");
        assertThat(row(appt).get("status")).isEqualTo("EXAMINING");
    }

    @Test
    @DisplayName("chỉ định ghi kỹ thuật viên được giao; sửa chỉ định vẫn giữ người đã chọn")
    void chiDinhGhiKtv() {
        long appt = examining("Bệnh nhân A");
        order(appt, technicianId()).expectStatus(200);
        assertThat(technicianOf(appt)).isEqualTo(technicianId());
        doctor.post("/api/staff/exam/" + checkinId(appt) + "/undo-order", body()).expectStatus(200);
        assertThat(technicianOf(appt)).isEqualTo(technicianId());
    }

    @Test
    @DisplayName("tự động mời vào ghế không xoá kỹ thuật viên được giao")
    void tuDongMoiGiuKtv() {
        autoInvite(true);
        long appt = examining("Bệnh nhân A");
        order(appt, ktv2Id).expectStatus(200);
        assertThat(row(appt).get("status")).isEqualTo("IN_ROOM");
        assertThat(technicianOf(appt)).isEqualTo(ktv2Id);
    }

    @Test
    @DisplayName("kỹ thuật viên mời người kế tiếp chỉ lấy bệnh nhân được giao cho mình")
    void moiTiepChiLayNguoiCuaMinh() {
        long p1 = examining("Người của Mai");
        order(p1, ktv2Id).expectStatus(200);
        long p2 = examining("Người của Hoa");
        order(p2, technicianId()).expectStatus(200);
        ktv1.post("/api/staff/treatment/invite", body()).expectStatus(200);
        assertThat(row(p2).get("status")).isEqualTo("IN_ROOM");
        assertThat(row(p1).get("status")).isEqualTo("WAITING_TREATMENT");
        assertThat(technicianOf(p2)).isEqualTo(technicianId());
        // Mời đúng người của kỹ thuật viên khác thì bị chặn
        ktv1.post("/api/staff/treatment/" + checkinId(p1) + "/seat", body()).expectStatus(403);
    }

    @Test
    @DisplayName("kỹ thuật viên khác không lưu được báo cáo; người được giao lưu được và vẫn được ghi tên")
    void ktvKhacKhongLuuBaoCao() {
        autoInvite(true);
        long appt = examining("Bệnh nhân A");
        order(appt, technicianId()).expectStatus(200);
        var res = report(ktv2, appt).expectStatus(403);
        assertThat(res.json().get("error").get("message").stringValue()).isEqualTo("Bệnh nhân này do kỹ thuật viên Phạm Thị Hoa điều trị.");
        ktv2.post("/api/staff/treatment/" + checkinId(appt) + "/undo-seat", body()).expectStatus(403);
        report(ktv1, appt).expectStatus(200);
        assertThat(row(appt).get("status")).isEqualTo("WAITING_CONCLUSION");
        assertThat(technicianOf(appt)).isEqualTo(technicianId());
    }

    @Test
    @DisplayName("quản trị viên lưu báo cáo thay, kỹ thuật viên được giao vẫn được ghi tên")
    void adminLuuThay() {
        autoInvite(true);
        long appt = examining("Bệnh nhân A");
        order(appt, technicianId()).expectStatus(200);
        report(clinicStaff(), appt).expectStatus(200);
        assertThat(technicianOf(appt)).isEqualTo(technicianId());
    }

    @Test
    @DisplayName("lượt cũ đang ở ghế chưa có kỹ thuật viên: ai lưu báo cáo thì được ghi là người điều trị")
    void dongCuChuaCoKtv() {
        autoInvite(true);
        long appt = examining("Bệnh nhân cũ");
        order(appt, technicianId()).expectStatus(200);
        jdbc.update("UPDATE checkins SET technician_id = NULL WHERE appointment_id = ?", appt);
        report(ktv2, appt).expectStatus(200);
        assertThat(technicianOf(appt)).isEqualTo(ktv2Id);
    }

    @Test
    @DisplayName("lượt cũ chờ điều trị chưa có kỹ thuật viên: kỹ thuật viên nào bấm mời người kế tiếp cũng mời được")
    void dongCuChoDieuTriMoiDuoc() {
        long appt = examining("Bệnh nhân cũ");
        order(appt, technicianId()).expectStatus(200);
        jdbc.update("UPDATE checkins SET technician_id = NULL WHERE appointment_id = ?", appt);
        ktv2.post("/api/staff/treatment/invite", body()).expectStatus(200);
        assertThat(row(appt).get("status")).isEqualTo("IN_ROOM");
    }

    @Test
    @DisplayName("bác sĩ chuyển kỹ thuật viên khi bệnh nhân còn chờ chỗ: người mới mời và lưu được báo cáo")
    void chuyenKtvKhiChoCho() {
        long appt = examining("Bệnh nhân A");
        order(appt, technicianId()).expectStatus(200);
        doctor.post("/api/staff/exam/" + checkinId(appt) + "/technician", body("technicianId", String.valueOf(ktv2Id))).expectStatus(200);
        assertThat(technicianOf(appt)).isEqualTo(ktv2Id);
        ktv1.post("/api/staff/treatment/invite", body()).expectStatus(409);
        assertThat(row(appt).get("status")).isEqualTo("WAITING_TREATMENT");
        ktv2.post("/api/staff/treatment/invite", body()).expectStatus(200);
        assertThat(row(appt).get("status")).isEqualTo("IN_ROOM");
        report(ktv1, appt).expectStatus(403);
        report(ktv2, appt).expectStatus(200);
    }

    @Test
    @DisplayName("bệnh nhân đã vào chỗ điều trị hoặc đã lưu báo cáo thì không chuyển kỹ thuật viên được")
    void chuyenKtvKhiDaVaoCho() {
        autoInvite(true);
        long appt = examining("Bệnh nhân A");
        order(appt, technicianId()).expectStatus(200);
        assertThat(row(appt).get("status")).isEqualTo("IN_ROOM");
        for (int i = 0; i < 2; i++) {
            var res = doctor.post("/api/staff/exam/" + checkinId(appt) + "/technician", body("technicianId", String.valueOf(ktv2Id))).expectStatus(409);
            assertThat(res.json().get("error").get("code").stringValue()).isEqualTo("NOT_WAITING_TREATMENT");
            assertThat(res.json().get("error").get("message").stringValue()).isEqualTo("Bệnh nhân đã vào điều trị nên không chuyển kỹ thuật viên được.");
            assertThat(technicianOf(appt)).isEqualTo(technicianId());
            if (i == 0) report(ktv1, appt).expectStatus(200);
        }
    }

    @Test
    @DisplayName("bác sĩ khác không chuyển kỹ thuật viên cho bệnh nhân không phải của mình")
    void bacSiKhacKhongChuyenKtv() {
        long appt = examining("Bệnh nhân A");
        order(appt, technicianId()).expectStatus(200);
        TestClient other = loginAs(createUser("DOCTOR"));
        other.post("/api/staff/exam/" + checkinId(appt) + "/technician", body("technicianId", String.valueOf(ktv2Id))).expectStatus(403);
        assertThat(technicianOf(appt)).isEqualTo(technicianId());
    }
}
