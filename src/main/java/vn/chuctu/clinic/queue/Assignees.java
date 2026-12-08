package vn.chuctu.clinic.queue;

import java.util.Map;
import org.springframework.stereotype.Component;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.account.UserRepository;
import vn.chuctu.clinic.common.Errors;

/** Kiểm tra người được giao phụ trách bệnh nhân: đúng vai trò và tài khoản đang hoạt động. */
@Component
public class Assignees {

    private final UserRepository users;

    public Assignees(UserRepository users) {
        this.users = users;
    }

    /** Bác sĩ được lễ tân giao khám (trường doctorId). */
    public User requireDoctor(Long id) {
        return require(id, "DOCTOR", "doctorId", "Vui lòng chọn bác sĩ khám.", "Bác sĩ này không còn nhận bệnh nhân.");
    }

    /** Kỹ thuật viên được bác sĩ giao điều trị (trường technicianId). */
    public User requireTechnician(Long id) {
        return require(id, "TECHNICIAN", "technicianId", "Vui lòng chọn kỹ thuật viên.", "Kỹ thuật viên này không còn nhận bệnh nhân.");
    }

    private User require(Long id, String role, String field, String missing, String invalid) {
        if (id == null) throw Errors.validation(Map.of(field, missing));
        return users.findById(id).filter(u -> role.equals(u.getRole()) && u.isActive())
                .orElseThrow(() -> Errors.validation(Map.of(field, invalid)));
    }
}
