package vn.chuctu.clinic.patient;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import vn.chuctu.clinic.appointment.AppointmentService;
import vn.chuctu.clinic.common.Body;
import vn.chuctu.clinic.common.Errors;
import vn.chuctu.clinic.common.Paging;
import vn.chuctu.clinic.common.VnTime;
import vn.chuctu.clinic.patient.PatientForms.PatientData;
import vn.chuctu.clinic.record.RecordService;
import vn.chuctu.clinic.security.CurrentUser;

/** Hồ sơ bệnh nhân của Tiếp tân và Admin (UC.9.1 đến UC.9.5, UC.9.8), phần hồ sơ của routes/staff.routes.js. */
@RestController
@RequestMapping("/api/staff/patients")
public class StaffPatientController {


    private final PatientService patients;
    private final AppointmentService appointments;
    private final RecordService records;
    private final CurrentUser currentUser;
    private final Clock clock;

    public StaffPatientController(PatientService patients, AppointmentService appointments, RecordService records, CurrentUser currentUser,
            Clock clock) {
        this.records = records;
        this.patients = patients;
        this.appointments = appointments;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    private LocalDate today() {
        return VnTime.today(clock.instant());
    }

    @GetMapping
    Map<String, Object> list(@RequestParam(required = false) String q, @RequestParam(required = false) String locked,
            @RequestParam(required = false) String page, @RequestParam(required = false) String limit) {
        Paging paging = Paging.of(page, limit, 20);
        PatientService.PatientPage result = patients.searchPatients(q, locked, paging);
        Map<Long, LocalDate> lastVisits = patients.lastRecordDates(result.items().stream().map(Patient::getId).toList());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Patient patient : result.items()) {
            Map<String, Object> item = patients.toPublic(patient);
            LocalDate last = lastVisits.get(patient.getId());
            item.put("lastVisitDate", last == null ? null : last.toString());
            items.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", result.total());
        out.put("page", paging.page());
        out.put("limit", paging.limit());
        return out;
    }

    @PostMapping
    ResponseEntity<Map<String, Object>> create(@RequestBody(required = false) JsonNode json) {
        Body body = Body.of(json);
        PatientData data = PatientForms.staffCreate(body, today());
        boolean confirmDuplicate = isTrue(body.node("confirmDuplicate"));
        PatientService.CreateResult result;
        try {
            result = patients.staffCreatePatient(data, currentUser.require(), confirmDuplicate);
        } catch (DataIntegrityViolationException e) {
            throw accountRaced();
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(withAccount(result));
    }

    /** Tạo hoặc gắn tài khoản website cho hồ sơ chưa thuộc tài khoản nào. */
    @PostMapping("/{id}/account")
    Map<String, Object> linkAccount(@PathVariable long id, @RequestBody(required = false) JsonNode json) {
        String relationship = PatientForms.linkAccount(Body.of(json));
        try {
            return withAccount(patients.linkAccount(id, relationship));
        } catch (DataIntegrityViolationException e) {
            throw accountRaced();
        }
    }

    private static boolean isTrue(JsonNode node) {
        return node != null && node.isBoolean() && node.booleanValue();
    }

    private Map<String, Object> withAccount(PatientService.CreateResult result) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("patient", patients.toPublic(result.patient()));
        out.put("account", result.account());
        return out;
    }

    /** Người khác vừa lập tài khoản cùng số điện thoại (bệnh nhân tự đăng ký, quầy khác) trong lúc tiếp tân tạo tài khoản. */
    private static RuntimeException accountRaced() {
        return Errors.conflict("Số điện thoại này vừa được dùng để tạo tài khoản. Cô chú thử lại.", "PHONE_TAKEN");
    }

    @GetMapping("/{id}")
    Map<String, Object> get(@PathVariable long id) {
        Patient patient = patients.getPatient(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("patient", patients.toPublic(patient));
        out.put("appointments", appointments.listPatientAppointments(patient.getId()));
        out.put("records", records.listPatientRecords(patient.getId()));
        return out;
    }

    @PatchMapping("/{id}")
    Map<String, Object> update(@PathVariable long id, @RequestBody(required = false) JsonNode json) {
        PatientData data = PatientForms.staffUpdate(Body.of(json), today());
        return Map.of("patient", patients.toPublic(patients.staffUpdatePatient(id, data)));
    }
}
