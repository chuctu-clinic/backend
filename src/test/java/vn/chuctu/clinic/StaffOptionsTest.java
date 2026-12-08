package vn.chuctu.clinic;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import vn.chuctu.clinic.account.User;

/** Danh sách bác sĩ, kỹ thuật viên để lễ tân và bác sĩ chọn khi giao bệnh nhân (GET /api/staff/staff-options). */
class StaffOptionsTest extends IntegrationTest {

    private static List<String> names(JsonNode json) {
        List<String> out = new ArrayList<>();
        for (JsonNode s : json.get("staff")) {
            assertThat(s.get("id").isString()).isTrue();
            out.add(s.get("fullName").stringValue());
        }
        return out;
    }

    private User named(User user, String fullName) {
        jdbc.update("UPDATE users SET full_name = ? WHERE id = ?", fullName, user.getId());
        return user;
    }

    @Test
    @DisplayName("lễ tân xem được danh sách bác sĩ đang hoạt động, không có tài khoản bị khoá hay quản trị viên")
    void lietKeBacSiDangHoatDong() {
        named(createUser("DOCTOR"), "Bác sĩ Lan");
        named(createUser("DOCTOR"), "Bác sĩ Bình");
        User locked = named(createUser("DOCTOR"), "Bác sĩ đã nghỉ");
        jdbc.update("UPDATE users SET is_active = 0 WHERE id = ?", locked.getId());
        named(createUser("TECHNICIAN"), "Kỹ thuật viên Hoa");
        List<String> list = names(client().staff().get("/api/staff/staff-options?role=DOCTOR").expectStatus(200).json());
        // Chỉ bác sĩ đang hoạt động, sắp theo tên; không có quản trị viên hay kỹ thuật viên
        assertThat(list).containsExactly("Bác sĩ Bình", "Bác sĩ Lan");
    }

    @Test
    @DisplayName("bác sĩ xem được danh sách kỹ thuật viên")
    void lietKeKtv() {
        named(createUser("TECHNICIAN"), "Kỹ thuật viên Hoa");
        TestClient doctor = loginAs(createUser("DOCTOR"));
        List<String> list = names(doctor.get("/api/staff/staff-options?role=TECHNICIAN").expectStatus(200).json());
        assertThat(list).containsExactly("Kỹ thuật viên Hoa");
    }

    @Test
    @DisplayName("vai trò không phải bác sĩ hay kỹ thuật viên thì trả 400")
    void vaiTroLaTra400() {
        client().staff().get("/api/staff/staff-options?role=ADMIN").expectStatus(400);
        client().staff().get("/api/staff/staff-options").expectStatus(400);
    }

    @Test
    @DisplayName("bệnh nhân không xem được danh sách nhân viên")
    void benhNhanKhongGoiDuoc() {
        loginAs(createUser("USER")).get("/api/staff/staff-options?role=DOCTOR").expectStatus(403);
    }
}
