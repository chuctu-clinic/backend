package vn.chuctu.clinic.queue;

import java.util.Map;
import org.springframework.stereotype.Component;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.account.UserRepository;
import vn.chuctu.clinic.common.Errors;
import vn.chuctu.clinic.duty.DutyRosterService;

/** Kiểm tra người được giao phụ trách bệnh nhân: đúng vai trò, tài khoản đang hoạt động và đang trực nếu ca hiện tại đã có lịch. */
@Component
public class Assignees {

    private final UserRepository users;
    private final DutyRosterService duty;

    public Assignees(UserRepository users, DutyRosterService duty) {
        this.users = users;
        this.duty = duty;
    }

    /** Bác sĩ được lễ tân giao khám (trường doctorId). */
    public User requireDoctor(Long id) {
        return require(id, "DOCTOR", "doctorId", "Vui lòng chọn bác sĩ khám.", "Bác sĩ này không còn nhận bệnh nhân.", "Bác sĩ này không trực ca hiện tại.");
    }

    /** Kỹ thuật viên được bác sĩ giao điều trị (trường technicianId). */
    public User requireTechnician(Long id) {
        return require(id, "TECHNICIAN", "technicianId", "Vui lòng chọn kỹ thuật viên.", "Kỹ thuật viên này không còn nhận bệnh nhân.", "Kỹ thuật viên này không trực ca hiện tại.");
    }

    private User require(Long id, String role, String field, String missing, String invalid, String offShift) {
        if (id == null) throw Errors.validation(Map.of(field, missing));
        User user = users.findById(id).filter(u -> role.equals(u.getRole()) && u.isActive())
                .orElseThrow(() -> Errors.validation(Map.of(field, invalid)));
        // Ca hiện tại đã xếp người thì chỉ chọn được người trong ca; ca chưa xếp hoặc ngoài giờ thì không lọc
        DutyRosterService.OnDuty onDuty = duty.onDuty(role);
        if (onDuty.scheduled() && !onDuty.userIds().contains(user.getId())) {
            throw Errors.validation(Map.of(field, offShift));
        }
        return user;
    }
}
