package vn.chuctu.clinic.record;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.account.UserRepository;
import vn.chuctu.clinic.appointment.Appointment;
import vn.chuctu.clinic.appointment.AppointmentRepository;
import vn.chuctu.clinic.common.Constants;
import vn.chuctu.clinic.common.Errors;
import vn.chuctu.clinic.common.Opt;
import vn.chuctu.clinic.common.Tx;
import vn.chuctu.clinic.common.VnTime;
import vn.chuctu.clinic.patient.Patient;
import vn.chuctu.clinic.patient.PatientRepository;
import vn.chuctu.clinic.patient.PatientService;
import vn.chuctu.clinic.queue.Checkin;
import vn.chuctu.clinic.queue.CheckinRepository;
import vn.chuctu.clinic.queue.QueueService;
import vn.chuctu.clinic.record.RecordForms.RecordData;

/**
 * Bệnh án, tức phiếu kết quả khám (services/medicalRecord.service.js).
 *
 * <p>Lập phiếu là một giao dịch: lưu bệnh án, đổi phiếu khám sang COMPLETED và hoàn thành check-in (nhả chỗ) cùng thành công
 * hoặc cùng quay lui. Mời người kế tiếp vào chỗ vừa trống chạy sau khi giao dịch đã commit, ngoài mọi giao dịch, vì mỗi lần thử
 * một chỗ của hàng đợi là giao dịch riêng và không thấy dòng chưa commit.
 *
 * <p>Khung giờ sửa 24 giờ tính theo {@link Clock} (chỗ Node dùng Date.now). Không gọi các hàm ghi từ trong một giao dịch khác (xem {@link Tx}).
 */
@Service
public class RecordService {

    private static final Logger log = LoggerFactory.getLogger(RecordService.class);

    /** Phiếu kết quả chỉ sửa được trong 24 giờ kể từ lúc xác nhận. */
    public static final Duration EDIT_WINDOW = Duration.ofHours(24);

    private static final String NOT_FOUND = "Không tìm thấy phiếu kết quả.";

    private final MedicalRecordRepository records;
    private final MedicalRecordEditRepository edits;
    private final AppointmentRepository appointments;
    private final PatientRepository patients;
    private final UserRepository users;
    private final CheckinRepository checkins;
    private final QueueService queue;
    private final JdbcTemplate jdbc;
    private final Tx tx;
    private final Clock clock;

    public RecordService(MedicalRecordRepository records, MedicalRecordEditRepository edits, AppointmentRepository appointments,
            PatientRepository patients, UserRepository users, CheckinRepository checkins, QueueService queue, JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager, Clock clock) {
        this.records = records;
        this.edits = edits;
        this.appointments = appointments;
        this.patients = patients;
        this.users = users;
        this.checkins = checkins;
        this.queue = queue;
        this.jdbc = jdbc;
        this.tx = new Tx(transactionManager);
        this.clock = clock;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    // ---------- Hình dạng trả về giao diện ----------

    /** Tên kỹ thuật viên đã điều trị của từng phiếu (theo lượt check-in của phiếu); không điều trị thì không có trong kết quả. */
    private Map<Long, String> technicianNames(List<MedicalRecord> list) {
        Map<Long, String> out = new HashMap<>();
        List<Long> checkinIds = list.stream().map(MedicalRecord::getCheckinId).filter(java.util.Objects::nonNull).distinct().toList();
        if (checkinIds.isEmpty()) return out;
        String marks = String.join(",", java.util.Collections.nCopies(checkinIds.size(), "?"));
        Map<Long, String> byCheckin = new HashMap<>();
        jdbc.query("SELECT c.id, u.full_name FROM checkins c JOIN users u ON u.id = c.technician_id WHERE c.id IN (" + marks + ")",
                rs -> { byCheckin.put(rs.getLong(1), rs.getString(2)); }, checkinIds.toArray());
        for (MedicalRecord r : list) {
            if (r.getCheckinId() != null && byCheckin.containsKey(r.getCheckinId())) out.put(r.getId(), byCheckin.get(r.getCheckinId()));
        }
        return out;
    }

    /** recordView của Node. {@code appt} và {@code patient} có thể null. */
    private Map<String, Object> recordView(MedicalRecord r, Appointment appt, Patient patient, List<MedicalRecordEdit> history) {
        return recordView(r, appt, patient, history, technicianNames(List.of(r)).get(r.getId()));
    }

    private Map<String, Object> recordView(MedicalRecord r, Appointment appt, Patient patient, List<MedicalRecordEdit> history,
            String technicianName) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", String.valueOf(r.getId()));
        out.put("appointmentId", String.valueOf(r.getAppointmentId()));
        out.put("patientId", String.valueOf(r.getPatientId()));
        out.put("visitDate", r.getVisitDate().toString());
        out.put("diagnosis", r.getDiagnosis());
        out.put("pulse", r.getPulse());
        out.put("bloodPressure", r.getBloodPressure());
        Map<String, Object> notes = new LinkedHashMap<>();
        notes.put("acupuncture", r.getTreatmentAcupuncture());
        notes.put("acupressure", r.getTreatmentAcupressure());
        notes.put("physio", r.getTreatmentPhysio());
        notes.put("other", r.getTreatmentOther());
        out.put("treatmentNotes", notes);
        out.put("medicalHistory", r.getMedicalHistory());
        out.put("advice", r.getAdvice());
        out.put("followUpDate", r.getFollowUpDate() == null ? null : r.getFollowUpDate().toString());
        out.put("doctorName", r.getDoctorName());
        // Người lập phiếu: chỉ người này (hoặc Quản trị viên) sửa được phiếu
        out.put("recordedById", r.getRecordedBy() == null ? null : String.valueOf(r.getRecordedBy()));
        // Kỹ thuật viên đã điều trị (null khi bác sĩ kết luận thẳng, không qua điều trị)
        out.put("technicianName", technicianName);
        List<Map<String, Object>> editHistory = new ArrayList<>();
        for (MedicalRecordEdit h : history) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("editedByName", h.getEditedByName());
            item.put("editedAt", h.getEditedAt());
            item.put("changes", h.getChanges());
            editHistory.add(item);
        }
        out.put("editHistory", editHistory);
        out.put("createdAt", r.getCreatedAt());
        out.put("updatedAt", r.getUpdatedAt());
        out.put("editableUntil", r.getCreatedAt() == null ? null : r.getCreatedAt().plus(EDIT_WINDOW));
        if (appt == null) {
            out.put("appointment", null);
        } else {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("id", String.valueOf(appt.getId()));
            a.put("ticketCode", appt.getTicketCode());
            a.put("slotStart", appt.getSlotStart());
            a.put("serviceType", appt.getServiceType());
            a.put("serviceLabel", Constants.SERVICE_TYPES.get(appt.getServiceType()));
            out.put("appointment", a);
        }
        if (patient == null) {
            out.put("patient", null);
        } else {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("id", String.valueOf(patient.getId()));
            p.put("fullName", patient.getFullName());
            p.put("patientCode", patient.getPatientCode());
            p.put("dob", PatientService.midnightUtc(patient.getDob()));
            p.put("birthYear", patient.getBirthYear() != null ? patient.getBirthYear()
                    : patient.getDob() != null ? Integer.valueOf(patient.getDob().getYear()) : null);
            p.put("phone", patient.getPhone());
            out.put("patient", p);
        }
        return out;
    }

    /** viewsFor của Node: thêm tên người ghi (recordedByName). Gom dữ liệu liên quan theo lô. */
    private List<Map<String, Object>> viewsFor(List<MedicalRecord> list) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (list.isEmpty()) return out;
        Map<Long, Appointment> apptMap = new HashMap<>();
        for (Appointment a : appointments.findAllById(list.stream().map(MedicalRecord::getAppointmentId).toList())) apptMap.put(a.getId(), a);
        Map<Long, Patient> patientMap = new HashMap<>();
        for (Patient p : patients.findAllById(list.stream().map(MedicalRecord::getPatientId).toList())) patientMap.put(p.getId(), p);
        Map<Long, String> staffNames = new HashMap<>();
        for (User u : users.findAllById(list.stream().map(MedicalRecord::getRecordedBy).toList())) staffNames.put(u.getId(), u.getFullName());
        Map<Long, List<MedicalRecordEdit>> history = new HashMap<>();
        for (MedicalRecordEdit e : edits.findByMedicalRecordIdInOrderByIdAsc(list.stream().map(MedicalRecord::getId).toList())) {
            history.computeIfAbsent(e.getMedicalRecordId(), k -> new ArrayList<>()).add(e);
        }
        Map<Long, String> technicians = technicianNames(list);
        for (MedicalRecord r : list) {
            Map<String, Object> view = recordView(r, apptMap.get(r.getAppointmentId()), patientMap.get(r.getPatientId()),
                    history.getOrDefault(r.getId(), List.of()), technicians.get(r.getId()));
            view.put("recordedByName", staffNames.get(r.getRecordedBy()));
            out.add(view);
        }
        return out;
    }

    // ---------- Lập và sửa ----------

    /**
     * Bác sĩ kết luận và lập phiếu kết quả; phiếu khám chuyển Đã hoàn thành (UC.9.7, UC.10.4). Chỉ khi bệnh nhân đang khám sơ bộ
     * (không cần điều trị) hoặc đã điều trị xong và chờ kết luận, và chỉ bác sĩ đã gọi khám (hoặc Quản trị viên) mới lập được.
     */
    public Map<String, Object> createRecord(User staff, long appointmentId, RecordData data) {
        Appointment appt = appointments.findById(appointmentId).orElseThrow(() -> Errors.notFound("Không tìm thấy phiếu khám."));
        if (!"IN_PROGRESS".equals(appt.getStatus())) {
            throw Errors.conflict("Chỉ lập phiếu kết quả cho người đang được khám.", "NOT_IN_PROGRESS");
        }
        Patient patient = patients.findById(appt.getPatientId()).orElseThrow(() -> Errors.notFound("Không tìm thấy hồ sơ bệnh nhân."));
        if (patient.isLocked()) throw Errors.forbidden("Hồ sơ đang bị khoá nên không ghi nhận lượt khám mới.");
        if (records.existsByAppointmentId(appt.getId())) throw recordExists();

        Checkin checkin = checkins.findFirstByAppointmentIdAndStatusIn(appt.getId(), QueueService.ACTIVE)
                .orElseThrow(() -> Errors.conflict("Chỉ lập phiếu kết quả cho người đang được khám.", "NOT_IN_PROGRESS"));
        if ("WAITING_TREATMENT".equals(checkin.getStatus()) || "IN_ROOM".equals(checkin.getStatus())) {
            throw Errors.conflict("Bệnh nhân đang điều trị. Chờ kỹ thuật viên lưu báo cáo điều trị rồi mới kết luận.", "NOT_READY");
        }
        if (!"EXAMINING".equals(checkin.getStatus()) && !"WAITING_CONCLUSION".equals(checkin.getStatus())) {
            throw Errors.conflict("Chỉ lập phiếu kết quả cho người đang được khám.", "NOT_IN_PROGRESS");
        }
        queue.assertOwnPatient(staff, checkin);
        assertRequired(data, true);
        Instant now = now();
        MedicalRecord record = new MedicalRecord();
        record.setPatientId(appt.getPatientId());
        record.setAppointmentId(appt.getId());
        record.setCheckinId(checkin.getId());
        record.setVisitDate(data.visitDate().get() != null ? data.visitDate().get() : VnTime.today(now));
        record.setDiagnosis(data.diagnosis().get());
        record.setPulse(data.pulse().get());
        record.setBloodPressure(data.bloodPressure().get());
        record.setTreatmentAcupuncture(data.acupuncture().get());
        record.setTreatmentAcupressure(data.acupressure().get());
        record.setTreatmentPhysio(data.physio().get());
        record.setTreatmentOther(data.other().get());
        record.setMedicalHistory(data.medicalHistory().get());
        record.setAdvice(data.advice().get());
        record.setFollowUpDate(data.followUpDate().get());
        // Không ghi tên bác sĩ thì lấy tên bác sĩ đang lập phiếu
        String doctorName = data.doctorName().get();
        if (doctorName == null && "DOCTOR".equals(staff.getRole())) doctorName = staff.getFullName();
        record.setDoctorName(doctorName);
        record.setRecordedBy(staff.getId());

        MedicalRecord saved;
        try {
            saved = tx.run(() -> {
                // Thứ tự khoá cố định: phiếu khám, check-in, rồi mới đến bệnh án
                int moved = jdbc.update("UPDATE appointments SET status = 'COMPLETED', updated_at = ? WHERE id = ? AND status = 'IN_PROGRESS'",
                        Tx.utc(now), appt.getId());
                if (moved != 1) throw Errors.conflict("Chỉ lập phiếu kết quả cho người đang được khám.", "NOT_IN_PROGRESS");
                if (!queue.markCheckinCompleted(checkin.getId(), now)) {
                    throw Errors.conflict("Phiếu khám vừa thay đổi trạng thái, vui lòng tải lại.", "STALE");
                }
                return records.saveAndFlush(record);
            });
        } catch (DataIntegrityViolationException e) {
            if (records.existsByAppointmentId(appt.getId())) throw recordExists();
            throw e;
        }
        // Chỗ điều trị đã được trả lúc kỹ thuật viên lưu báo cáo, nên kết luận không làm đổi chỗ
        return recordView(saved, appt, patient, List.of());
    }

    private static RuntimeException recordExists() {
        return Errors.conflict("Phiếu khám này đã có phiếu kết quả.", "RECORD_EXISTS");
    }

    /**
     * Chẩn đoán và lời khuyên của bác sĩ bắt buộc (khớp validateRecord ở giao diện): lập phiếu thì phải có; sửa phiếu thì không
     * gửi là giữ nguyên, gửi trống là xoá nên bị từ chối.
     */
    private static void assertRequired(RecordData data, boolean creating) {
        Map<String, String> fields = new LinkedHashMap<>();
        if (missing(data.diagnosis(), creating)) fields.put("diagnosis", "Vui lòng nhập chẩn đoán.");
        if (missing(data.advice(), creating)) fields.put("advice", "Vui lòng nhập lời khuyên của bác sĩ.");
        if (!fields.isEmpty()) throw Errors.validation(fields);
    }

    private static boolean missing(vn.chuctu.clinic.common.Opt<String> value, boolean creating) {
        return creating ? value.get() == null : value.isPresent() && value.get() == null;
    }

    /** Sửa phiếu kết quả; ghi lại người sửa, thời điểm và nội dung thay đổi (UC.9.9). */
    public Map<String, Object> updateRecord(User staff, long recordId, RecordData data) {
        assertRequired(data, false);
        MedicalRecord peek = records.findById(recordId).orElseThrow(() -> Errors.notFound(NOT_FOUND));
        Patient patient = patients.findById(peek.getPatientId()).orElseThrow(() -> Errors.notFound("Không tìm thấy hồ sơ bệnh nhân."));
        if (patient.isLocked()) throw Errors.forbidden("Hồ sơ đang bị khoá nên không sửa được phiếu kết quả.");

        MedicalRecord record = tx.run(() -> {
            // Khoá dòng: hai người sửa cùng lúc xếp hàng và mỗi người so với giá trị mới nhất
            MedicalRecord r = records.findForUpdate(recordId).orElseThrow(() -> Errors.notFound(NOT_FOUND));
            Instant now = now();
            assertOwnRecord(staff, r);
            if (now.toEpochMilli() - r.getCreatedAt().toEpochMilli() > EDIT_WINDOW.toMillis()) {
                throw Errors.forbidden("Phiếu kết quả chỉ sửa được trong 24 giờ sau khi xác nhận.");
            }
            Map<String, Object> changes = new LinkedHashMap<>();
            if (change(changes, "diagnosis", data.diagnosis(), r.getDiagnosis())) r.setDiagnosis(data.diagnosis().get());
            if (change(changes, "pulse", data.pulse(), r.getPulse())) r.setPulse(data.pulse().get());
            if (change(changes, "bloodPressure", data.bloodPressure(), r.getBloodPressure())) r.setBloodPressure(data.bloodPressure().get());
            if (change(changes, "medicalHistory", data.medicalHistory(), r.getMedicalHistory())) r.setMedicalHistory(data.medicalHistory().get());
            if (change(changes, "advice", data.advice(), r.getAdvice())) r.setAdvice(data.advice().get());
            if (change(changes, "doctorName", data.doctorName(), r.getDoctorName())) r.setDoctorName(data.doctorName().get());
            if (data.followUpDate().isPresent()) {
                LocalDate next = data.followUpDate().get();
                if (!Objects.equals(next, r.getFollowUpDate())) {
                    changes.put("followUpDate", fromTo(r.getFollowUpDate() == null ? null : r.getFollowUpDate().toString(),
                            next == null ? null : next.toString()));
                    r.setFollowUpDate(next);
                }
            }
            if (change(changes, "treatmentNotes.acupuncture", data.acupuncture(), r.getTreatmentAcupuncture())) {
                r.setTreatmentAcupuncture(data.acupuncture().get());
            }
            if (change(changes, "treatmentNotes.acupressure", data.acupressure(), r.getTreatmentAcupressure())) {
                r.setTreatmentAcupressure(data.acupressure().get());
            }
            if (change(changes, "treatmentNotes.physio", data.physio(), r.getTreatmentPhysio())) r.setTreatmentPhysio(data.physio().get());
            if (change(changes, "treatmentNotes.other", data.other(), r.getTreatmentOther())) r.setTreatmentOther(data.other().get());

            if (!changes.isEmpty()) {
                MedicalRecordEdit edit = new MedicalRecordEdit();
                edit.setMedicalRecordId(r.getId());
                edit.setEditedBy(staff.getId());
                edit.setEditedByName(staff.getFullName());
                edit.setEditedAt(now);
                edit.setChanges(changes);
                edits.save(edit);
                r = records.saveAndFlush(r);
            }
            return r;
        });
        Appointment appt = appointments.findById(record.getAppointmentId()).orElse(null);
        return recordView(record, appt, patient, edits.findByMedicalRecordIdInOrderByIdAsc(List.of(record.getId())));
    }

    /** Chỉ người lập phiếu kết quả sửa được phiếu; Quản trị viên sửa được mọi phiếu. */
    private void assertOwnRecord(User staff, MedicalRecord r) {
        if ("ADMIN".equals(staff.getRole()) || staff.getId().equals(r.getRecordedBy())) return;
        String name = r.getRecordedBy() == null ? null : users.findById(r.getRecordedBy()).map(User::getFullName).orElse(null);
        throw Errors.forbidden("Phiếu kết quả này do " + (name == null ? "bác sĩ khác" : "bác sĩ " + name) + " lập nên chỉ bác sĩ đó sửa được.");
    }

    /** Ghi một thay đổi vào {@code changes} nếu ô được gửi và khác giá trị cũ. Trả về true khi cần cập nhật. */
    private static boolean change(Map<String, Object> changes, String key, Opt<String> next, String current) {
        if (next.isAbsent() || Objects.equals(next.get(), current)) return false;
        changes.put(key, fromTo(current, next.get()));
        return true;
    }

    private static Map<String, Object> fromTo(Object from, Object to) {
        Map<String, Object> pair = new LinkedHashMap<>();
        pair.put("from", from);
        pair.put("to", to);
        return pair;
    }

    // ---------- Xem (nhân viên) ----------

    /** Bệnh án của một phiếu khám, null nếu chưa có. */
    @Transactional(readOnly = true)
    public Map<String, Object> getRecordByAppointment(long appointmentId) {
        return records.findByAppointmentId(appointmentId).map(r -> viewsFor(List.of(r)).get(0)).orElse(null);
    }

    /** Lịch sử khám chỉ gồm các lượt thuộc hồ sơ đang tra cứu (BR.39). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listPatientRecords(long patientId) {
        return viewsFor(records.findByPatientIdOrderByVisitDateDescCreatedAtDescIdDesc(patientId));
    }

    // ---------- Người dùng ----------

    private static Map<String, Object> forUser(Map<String, Object> view) {
        view.remove("editHistory");
        view.remove("recordedByName");
        view.remove("recordedById");
        return view;
    }

    /** Kết quả khám chỉ hiện sau khi phòng khám đã ghi nhận (BR.21) và thuộc hồ sơ của tài khoản (BR.20). */
    @Transactional(readOnly = true)
    public Map<String, Object> getUserResult(User user, long appointmentId) {
        MedicalRecord record = records.findOwnedByAppointment(appointmentId, user.getId())
                .orElseThrow(() -> Errors.notFound("Phiếu khám này chưa có kết quả."));
        return forUser(viewsFor(List.of(record)).get(0));
    }

    /** Lịch sử khám của các hồ sơ thuộc tài khoản; patientId (nếu có) lọc theo một hồ sơ. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listUserHistory(User user, String patientId) {
        Long only = null;
        if (patientId != null && !patientId.isEmpty()) {
            try {
                only = Long.parseLong(patientId);
            } catch (NumberFormatException e) {
                return List.of();
            }
        }
        return viewsFor(records.listOwned(user.getId(), only)).stream().map(RecordService::forUser).toList();
    }

    /**
     * Tổng hợp hồ sơ bệnh án (trang mở từ mã QR): các lần khám đã kết luận của hồ sơ, mới nhất trước, mỗi lần kèm phần tiếp nhận,
     * khám lâm sàng, chỉ định và báo cáo điều trị của lượt check-in. Nơi gọi đã kiểm hồ sơ thuộc tài khoản đang đăng nhập.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> patientSummary(long patientId, Map<String, Object> patientView) {
        List<MedicalRecord> list = records.findByPatientIdOrderByVisitDateDescCreatedAtDescIdDesc(patientId);
        Map<Long, Checkin> checkinMap = new HashMap<>();
        List<Long> checkinIds = list.stream().map(MedicalRecord::getCheckinId).filter(Objects::nonNull).toList();
        for (Checkin c : checkins.findAllById(checkinIds)) checkinMap.put(c.getId(), c);
        List<Map<String, Object>> views = viewsFor(list);
        List<Map<String, Object>> visits = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Map<String, Object> view = forUser(views.get(i));
            Long checkinId = list.get(i).getCheckinId();
            view.put("checkin", checkinId == null ? null : checkinSummary(checkinMap.get(checkinId)));
            visits.add(view);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("patient", patientView);
        out.put("medicalHistory", visits.isEmpty() ? null : visits.get(0).get("medicalHistory"));
        out.put("visits", visits);
        return out;
    }

    /** Phần tiếp nhận và điều trị của một lượt cho bệnh nhân xem: không có mã nhân viên. */
    private static Map<String, Object> checkinSummary(Checkin c) {
        if (c == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("checkInTime", c.getCheckInTime());
        out.put("symptoms", c.getSymptoms());
        out.put("prelimDiagnosis", c.getPrelimDiagnosis());
        out.put("prelimPulse", c.getPrelimPulse());
        out.put("prelimBloodPressure", c.getPrelimBloodPressure());
        out.put("treatmentKinds", QueueService.kinds(c.getTreatmentKinds()));
        out.put("treatmentOrder", c.getTreatmentOrder());
        out.put("treatmentOther", c.getTreatmentOther());
        out.put("orderedAt", c.getOrderedAt());
        out.put("reportAcupuncture", c.getReportAcupuncture());
        out.put("reportAcupressure", c.getReportAcupressure());
        out.put("reportPhysio", c.getReportPhysio());
        out.put("reportOther", c.getReportOther());
        out.put("reportNote", c.getReportNote());
        out.put("treatedAt", c.getTreatedAt());
        return out;
    }
}
