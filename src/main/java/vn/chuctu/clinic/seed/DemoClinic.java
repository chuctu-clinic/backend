package vn.chuctu.clinic.seed;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import vn.chuctu.clinic.account.User;
import vn.chuctu.clinic.account.UserRepository;
import vn.chuctu.clinic.common.Counters;
import vn.chuctu.clinic.common.Rules;
import vn.chuctu.clinic.common.Tx;
import vn.chuctu.clinic.common.VnTime;
import vn.chuctu.clinic.duty.Shift;
import vn.chuctu.clinic.patient.Patient;
import vn.chuctu.clinic.patient.PatientService;
import vn.chuctu.clinic.patient.PatientService.PatientInput;
import vn.chuctu.clinic.queue.QueueService;
import vn.chuctu.clinic.queue.Settings;

/**
 * Dữ liệu mẫu cho mọi khu (bệnh nhân, Tiếp tân, Bác sĩ, Kỹ thuật viên, Admin), chỉ dùng ở chế độ demo. Mọi mốc giờ tính theo
 * lúc khởi động server, nên mở lúc nào cũng có một ngày làm việc "đang diễn ra":
 * <ul>
 * <li>Tài khoản bệnh nhân {@value #MAIN_PHONE}: 4 hồ sơ (bản thân, vợ, con, cha đã khoá), phiếu ở mọi trạng thái người dùng
 * thấy (đã đặt, đã được tiếp nhận hôm nay, đã hoàn thành có kết quả, đã huỷ, tự huỷ vì không đến), phiếu kết quả đã sửa.
 * <li>Lịch trong ngày: đủ trạng thái phiếu Đã đặt / Đã check-in / Đang khám / Đã hoàn thành / Đã huỷ, online lẫn tại quầy.
 * <li>Lượt khám hôm nay ở đủ 6 bước: Chờ khám, Đang khám (mỗi bác sĩ một người), Chờ điều trị, Đang điều trị (chỗ 1, 2, 4, 5;
 * chỗ 3 trống), Chờ kết luận, Đã hoàn thành (có phiếu còn sửa được và phiếu đã sửa). Tắt tự động mời.
 * <li>Hồ sơ bệnh nhân: hơn 60 hồ sơ, lịch sử khám 2 tháng kèm phiếu kết quả (có lượt bác sĩ kết luận thẳng, không qua điều
 * trị), 2 hồ sơ bị khoá, vài hồ sơ trùng số điện thoại, phiếu đổi giờ, phiếu tự huỷ vì không đến.
 * <li>Các ngày tới: phiếu đã đặt để thử đặt hộ, đổi giờ; khung 9:00 ngày mai đã đủ chỗ.
 * </ul>
 * Phiếu và check-in được ghi thẳng vào CSDL (không qua luật "khung giờ đã qua"), nên mở buổi tối vẫn có dữ liệu. Mọi phiếu
 * chưa huỷ đều tính vào bộ đếm khung giờ và không khung nào vượt sức chứa, để số chỗ trống hiển thị đúng.
 */
@Component
public class DemoClinic {

    private static final long MIN = 60_000L;
    /** Tài khoản bệnh nhân mẫu: số thử nghiệm của Firebase, đăng nhập được cả khi SMS_PROVIDER=firebase. */
    public static final String MAIN_PHONE = "0987654321";
    private static final List<String> SLOTS = Rules.SLOTS;

    private static final List<String> WARDS = List.of(
            "Phường Bình Thạnh, TP. Hồ Chí Minh", "Phường Gia Định, TP. Hồ Chí Minh", "Phường Thạnh Mỹ Tây, TP. Hồ Chí Minh",
            "Phường Bình Lợi Trung, TP. Hồ Chí Minh", "Phường Sài Gòn, TP. Hồ Chí Minh", "Phường Bến Thành, TP. Hồ Chí Minh",
            "Phường Hạnh Thông, TP. Hồ Chí Minh", "Xã Long Thành, Tỉnh Đồng Nai");
    private static final List<String> STREETS = List.of("Điện Biên Phủ", "Xô Viết Nghệ Tĩnh", "Nơ Trang Long", "Bạch Đằng",
            "Phan Đăng Lưu", "Lê Quang Định", "Nguyễn Xí", "Đinh Bộ Lĩnh");

    private record Person(String fullName, String gender, int year) {}

    private static final List<Person> PEOPLE = List.of(
            new Person("Lý Thị Ngọc", "NU", 1951), new Person("Trương Văn Phúc", "NAM", 1946),
            new Person("Huỳnh Thị Sen", "NU", 1955), new Person("Đỗ Văn Lộc", "NAM", 1960),
            new Person("Mai Thị Hồng", "NU", 1949), new Person("Phan Văn Tài", "NAM", 1958),
            new Person("Bùi Thị Thu", "NU", 1963), new Person("Hồ Văn Sơn", "NAM", 1952),
            new Person("Lâm Thị Kim", "NU", 1957), new Person("Dương Văn Hải", "NAM", 1944),
            new Person("Châu Thị Nga", "NU", 1966), new Person("Tạ Văn Quang", "NAM", 1950),
            new Person("Quách Thị Yến", "NU", 1959), new Person("Kiều Văn Đức", "NAM", 1947),
            new Person("Tô Thị Hương", "NU", 1968), new Person("Lưu Văn Thành", "NAM", 1955),
            new Person("Vương Thị Liên", "NU", 1945), new Person("Cao Văn Minh", "NAM", 1962),
            new Person("Đinh Thị Xuân", "NU", 1953), new Person("La Văn Bảo", "NAM", 1971),
            new Person("Trịnh Thị Cúc", "NU", 1948), new Person("Hà Văn Nghĩa", "NAM", 1956),
            new Person("Từ Thị Mận", "NU", 1961), new Person("Ông Văn Tư", "NAM", 1943),
            new Person("Thái Thị Hoa", "NU", 1964), new Person("Diệp Văn Long", "NAM", 1969),
            new Person("Âu Thị Lành", "NU", 1950), new Person("Mạc Văn Toàn", "NAM", 1958),
            new Person("Lương Thị Bích", "NU", 1975), new Person("Phùng Văn Khải", "NAM", 1954),
            new Person("Nghiêm Thị Duyên", "NU", 1958), new Person("Văn Đình Hưng", "NAM", 1949),
            new Person("Giang Thị Phượng", "NU", 1962), new Person("Khổng Văn Tiến", "NAM", 1957),
            new Person("Lạc Thị Hạnh", "NU", 1953), new Person("Doãn Văn Nhân", "NAM", 1966),
            new Person("Bạch Thị Tuyết", "NU", 1947), new Person("Triệu Văn Lâm", "NAM", 1961),
            new Person("Thân Thị Oanh", "NU", 1970), new Person("Kim Văn Hoà", "NAM", 1945),
            new Person("Hứa Thị Loan", "NU", 1956), new Person("Ninh Văn Đạt", "NAM", 1963),
            new Person("Phí Thị Nhung", "NU", 1951), new Person("Lò Văn Sáng", "NAM", 1968),
            new Person("Uông Thị Vân", "NU", 1959), new Person("Chu Văn Thịnh", "NAM", 1952),
            new Person("Đàm Thị Hiền", "NU", 1965), new Person("Tăng Văn Phát", "NAM", 1948),
            new Person("Hồng Thị Ánh", "NU", 1972), new Person("Mã Văn Cường", "NAM", 1955),
            new Person("Sầm Thị Quế", "NU", 1946), new Person("Lê Văn Định", "NAM", 1960),
            new Person("Ung Thị Trinh", "NU", 1967), new Person("Viên Văn Hậu", "NAM", 1950));
    /** Số người có tài khoản website (phần còn lại là khách tiếp tân lập hồ sơ tại quầy). */
    private static final int ACCOUNTS = 26;

    /** Mẫu phiếu kết quả khám: nội dung dịch vụ, chẩn đoán, mạch, huyết áp, ghi chú điều trị (châm cứu, bấm huyệt, khác). */
    private record RecordTemplate(String service, String diagnosis, String pulse, String bloodPressure, String acupuncture,
            String acupressure, String other, boolean direct) {
        RecordTemplate(String service, String diagnosis, String pulse, String bloodPressure, String acupuncture, String acupressure,
                String other) {
            this(service, diagnosis, pulse, bloodPressure, acupuncture, acupressure, other, false);
        }
    }

    private static final List<RecordTemplate> RECORDS = List.of(
            new RecordTemplate("CHAM_CUU", "Đau mỏi vai gáy, tê tay phải do thoái hoá đốt sống cổ.", "78", "130/80",
                    "Châm cứu vùng vai gáy và tay phải, lưu kim 20 phút.", "Xoa bóp bấm huyệt vùng vai gáy.", null),
            new RecordTemplate("CHAM_CUU", "Đau thắt lưng, đau lan xuống chân trái.", "72", "140/85",
                    "Châm cứu vùng thắt lưng và chân trái, lưu kim 20 phút.", null, "Nằm giường cứng, tránh bê vác nặng."),
            new RecordTemplate("XOA_BOP_BAM_HUYET", "Co cứng cơ vùng lưng, mỏi vai do ngồi lâu.", "76", "125/80", null,
                    "Xoa bóp bấm huyệt vùng lưng và vai, 30 phút.", "Tập vươn vai nhẹ mỗi giờ khi ngồi làm việc."),
            new RecordTemplate("VAT_LY_TRI_LIEU", "Thoái hoá khớp gối hai bên, đi lại khó khăn.", "80", "135/85", null, null,
                    "Tập vận động khớp gối, chườm nóng 15 phút. Tập đi có người đỡ."),
            new RecordTemplate("BOC_THUOC", "Mệt mỏi, ăn ngủ kém, khí huyết yếu.", "82", "120/75", null, null,
                    "Bốc 7 thang thuốc Nam bổ khí huyết, sắc uống sau ăn sáng và tối."),
            new RecordTemplate("CHAM_CUU", "Di chứng tai biến, yếu nửa người trái.", "74", "150/90",
                    "Châm cứu phục hồi tay chân bên trái, lưu kim 25 phút.", "Xoa bóp tay chân bên trái.",
                    "Tập cầm nắm bằng tay trái tại nhà."),
            new RecordTemplate("CHUA_RO", "Mất ngủ kéo dài, hay đau đầu về chiều.", "84", "128/82",
                    "Châm cứu an thần, lưu kim 20 phút.", null, "Hạn chế trà, cà phê sau 15 giờ."),
            // Bác sĩ khám rồi kết luận thẳng, không chỉ định điều trị
            new RecordTemplate("CHUA_RO", "Đau đầu do căng thẳng, huyết áp ổn định, chưa cần điều trị.", "76", "125/80", null, null,
                    null, true),
            new RecordTemplate("BOC_THUOC", "Tái khám sau đợt điều trị: khớp gối đã đỡ đau, đi lại tốt hơn.", "74", "130/80", null,
                    null, null, true),
            new RecordTemplate("XOA_BOP_BAM_HUYET", "Chuột rút ban đêm, tê bì hai bàn chân.", "70", "118/76", null,
                    "Bấm huyệt hai chân, ngâm chân nước ấm.", "Uống đủ nước, ngâm chân nước ấm trước khi ngủ."));

    /** Tiền sử bệnh: mỗi mục một dòng, chỉ tên mục như bác sĩ tích ở form (8 mục của shared/domain/medicalHistory.js). */
    private static final List<String> HISTORIES = java.util.Arrays.asList(
            "Cao huyết áp",
            "Đái tháo đường\nThuốc đang sử dụng",
            "Phẫu thuật, chấn thương", "Dị ứng thuốc",
            "Hút thuốc, uống rượu bia",
            "Cao huyết áp\nTim mạch\nThuốc đang sử dụng",
            "Bệnh di truyền", null, null);
    private static final List<String> DOCTORS = List.of("BS. Nguyễn Văn An", "YS. Trần Thị Bích", "BS. Lê Minh Tuấn");
    /** Lời khuyên của bác sĩ (bắt buộc trên phiếu kết quả). */
    private static final List<String> ADVICES = List.of("Nghỉ ngơi hợp lý, tránh làm việc nặng trong tuần này.",
            "Tập vận động nhẹ mỗi sáng 15 phút, giữ ấm vùng đau.", "Ăn uống đủ chất, ngủ trước 22 giờ, hạn chế ngồi lâu.",
            "Uống đủ nước, tái khám ngay nếu đau tăng hoặc tê nhiều hơn.");
    private static final List<String> SERVICES = List.of("CHAM_CUU", "XOA_BOP_BAM_HUYET", "VAT_LY_TRI_LIEU", "BOC_THUOC", "CHUA_RO");
    private static final List<String> CANCEL_REASONS = List.of("Bận việc đột xuất", "Sức khoẻ không đi được",
            "Muốn đổi sang ngày giờ khác");
    /** Lý do tự huỷ phiếu không đến, giống AppointmentService.NO_SHOW_REASON. */
    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String NO_SHOW_REASON = vn.chuctu.clinic.appointment.AppointmentService.NO_SHOW_REASON;

    /** Hồ sơ cùng tài khoản đặt (user null: khách đến trực tiếp). */
    private record Who(Patient patient, User user) {}

    private record Cancel(String reason, User by, Instant at) {}

    private record Appt(long id, long patientId, String slotStart) {}

    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final PatientService patients;
    private final Counters counters;
    private final Settings settings;
    private final Clock clock;

    /** Số giả ngẫu nhiên cố định để mỗi lần khởi động ra cùng một bộ dữ liệu. */
    private long state;

    public DemoClinic(JdbcTemplate jdbc, UserRepository users, PatientService patients, Counters counters, Settings settings,
            Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.patients = patients;
        this.counters = counters;
        this.settings = settings;
        this.clock = clock;
    }

    private double rand() {
        state = (state * 1103515245L + 12345L) % 2147483648L;
        return state / 2147483648.0;
    }

    private <T> T pick(List<T> list) {
        return list.get((int) Math.floor(rand() * list.size()));
    }

    private int between(int a, int b) {
        return a + (int) Math.floor(rand() * (b - a + 1));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static Instant plusMinutes(Instant t, long minutes) {
        return t.plusMillis(minutes * MIN);
    }

    /** Khung giờ đang diễn ra lúc khởi động (ngoài giờ làm việc thì lấy khung gần nhất). */
    private static String currentSlot(Instant now) {
        int m = VnTime.minutesOfDay(now);
        String found = null;
        for (String s : SLOTS) if (VnTime.hhmmToMinutes(s) <= m) found = s;
        return found != null ? found : SLOTS.get(0);
    }

    private int slotCount(LocalDate date, String start) {
        List<Integer> rows = jdbc.query("SELECT `count` FROM slot_counters WHERE slot_date = ? AND start_time = ?",
                (rs, i) -> rs.getInt(1), date, start);
        return rows.isEmpty() ? 0 : rows.get(0);
    }

    /** Chọn khung còn chỗ, ưu tiên các khung trong danh sách; null nếu ngày đã kín. */
    private String freeSlot(LocalDate date, List<String> preferred) {
        List<String> order = new ArrayList<>(preferred);
        order.addAll(SLOTS);
        for (String start : order) if (slotCount(date, start) < Rules.SLOT_CAPACITY) return start;
        return null;
    }

    private long insertReturningId(String sql, Object... args) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    private Patient createPatient(PatientInput input, User account, String relationship, User createdBy) {
        return patients.createPatient(input, account == null ? null : account.getId(), relationship, createdBy.getId());
    }

    private Appt makeAppt(Patient patient, User user, User createdBy, LocalDate date, String start, String service, String source,
            String status, Instant createdAt, Cancel cancel) {
        return makeAppt(patient, user, createdBy, date, start, service, source, status, createdAt, cancel, null);
    }

    private Appt makeAppt(Patient patient, User user, User createdBy, LocalDate date, String start, String service, String source,
            String status, Instant createdAt, Cancel cancel, Long rescheduledFrom) {
        if (!status.equals("CANCELLED")) {
            // Giữ chỗ trong bộ đếm khung giờ như đặt lịch thật
            jdbc.update("INSERT INTO slot_counters (slot_date, start_time, `count`) VALUES (?, ?, 1) "
                    + "ON DUPLICATE KEY UPDATE `count` = `count` + 1", date, start);
        }
        long seq = counters.next("ticket-" + date);
        String ticket = "CT-PK-" + VnTime.yy(date) + "-" + VnTime.ddmm(date) + "-" + String.format("%03d", seq);
        Instant slotInstant = VnTime.slotInstant(date, start);
        Instant created = createdAt != null ? createdAt : slotInstant.minus(between(1, 6), ChronoUnit.DAYS);
        // Người dùng / tiếp tân huỷ thì ghi người huỷ; hệ thống tự huỷ (không đến) thì để trống
        Long cancelledBy = cancel == null || cancel.by() == null ? null : cancel.by().getId();
        long id = insertReturningId("INSERT INTO appointments (ticket_code, user_id, patient_id, service_type, slot_date, slot_start, "
                + "expected_time, status, source, created_by, rescheduled_from_id, cancel_reason, cancelled_by, cancelled_at, created_at, "
                + "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                ticket, user == null ? null : user.getId(), patient.getId(), service, date, start, Tx.utc(slotInstant), status,
                source, createdBy.getId(), rescheduledFrom, cancel == null ? null : cancel.reason(), cancelledBy,
                cancel == null ? null : Tx.utc(cancel.at()), Tx.utc(created), Tx.utc(now()));
        return new Appt(id, patient.getId(), start);
    }

    private long makeCheckin(Appt appt, LocalDate date, Instant checkInTime, String priority, String status, Integer seatNo,
            Instant enteredAt, Instant completedAt) {
        return insertReturningId("INSERT INTO checkins (appointment_id, patient_id, visit_date, check_in_time, priority_group, status, "
                + "seat_no, entered_at, completed_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                appt.id(), appt.patientId(), date, Tx.utc(checkInTime), priority, status, seatNo,
                enteredAt == null ? null : Tx.utc(enteredAt), completedAt == null ? null : Tx.utc(completedAt), Tx.utc(now()));
    }

    /** Bác sĩ, Kỹ thuật viên đang làm việc (Seeder tạo trước), theo thứ tự tạo; dùng luân phiên cho từng lượt khám. */
    private final List<User> doctors = new ArrayList<>();
    private final List<User> technicians = new ArrayList<>();
    private int doctorTurn;
    private int technicianTurn;

    private void loadStaff() {
        doctors.clear();
        technicians.clear();
        doctorTurn = 0;
        technicianTurn = 0;
        List<User> all = new ArrayList<>(users.findAll());
        all.sort(Comparator.comparing(User::getId));
        for (User u : all) {
            if (!u.isActive()) continue;
            if ("DOCTOR".equals(u.getRole())) doctors.add(u);
            if ("TECHNICIAN".equals(u.getRole())) technicians.add(u);
        }
    }

    /** Bác sĩ kế tiếp (null nếu chưa có tài khoản Bác sĩ nào). */
    private User nextDoctor() {
        return doctors.isEmpty() ? null : doctors.get(doctorTurn++ % doctors.size());
    }

    private User nextTechnician() {
        return technicians.isEmpty() ? null : technicians.get(technicianTurn++ % technicians.size());
    }

    private static Long idOf(User u) {
        return u == null ? null : u.getId();
    }

    /**
     * Lượt khám đã xong theo đúng quy trình: bác sĩ khám sơ bộ và chỉ định, kỹ thuật viên điều trị và báo cáo, bác sĩ kết luận
     * bằng phiếu kết quả (có lời khuyên). Mẫu "direct": bác sĩ kết luận thẳng, không chỉ định điều trị nên không có kỹ thuật
     * viên. Phiếu vật lý trị liệu ghi vào ô vật lý trị liệu, phiếu không châm cứu hay bấm huyệt ghi vào ô Khác.
     * Trả về id phiếu kết quả.
     */
    private long makeRecord(Appt appt, Long checkinId, LocalDate date, User staff, RecordTemplate tpl, String history) {
        return makeRecord(appt, checkinId, date, staff, tpl, history,
                rand() < 0.6 ? date.plusDays(pick(List.of(7, 10, 14))) : null);
    }

    private long makeRecord(Appt appt, Long checkinId, LocalDate date, User staff, RecordTemplate tpl, String history,
            LocalDate followUp) {
        String advice = pick(ADVICES);
        // Phiếu được xác nhận sau giờ khám khoảng 40 phút, để hạn sửa 24 giờ tính đúng theo ngày khám
        Instant confirmedAt = plusMinutes(VnTime.slotInstant(date, appt.slotStart()), 40);
        if (confirmedAt.isAfter(now())) confirmedAt = now();
        User doctor = nextDoctor();
        User technician = tpl.direct() ? null : nextTechnician();
        boolean physio = "VAT_LY_TRI_LIEU".equals(tpl.service());
        String physioNote = physio ? tpl.other() : null;
        String otherNote = physio ? null : tpl.other();
        List<String> kinds = new ArrayList<>();
        if (tpl.acupuncture() != null) kinds.add("CHAM_CUU");
        if (tpl.acupressure() != null) kinds.add("XOA_BOP_BAM_HUYET");
        if (physio) kinds.add("VAT_LY_TRI_LIEU");
        boolean otherKind = kinds.isEmpty() && !tpl.direct();
        if (otherKind) kinds.add("KHAC");
        String doctorName = doctor != null ? doctor.getFullName() : pick(DOCTORS);
        long recordedBy = doctor != null ? doctor.getId() : staff.getId();
        long recordId = insertReturningId("INSERT INTO medical_records (patient_id, appointment_id, checkin_id, visit_date, diagnosis, pulse, "
                + "blood_pressure, treatment_acupuncture, treatment_acupressure, treatment_physio, treatment_other, medical_history, advice, "
                + "follow_up_date, doctor_name, recorded_by, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                appt.patientId(), appt.id(), checkinId, date, tpl.diagnosis(), tpl.pulse(), tpl.bloodPressure(), tpl.acupuncture(),
                tpl.acupressure(), physioNote, otherNote, history, advice, followUp, doctorName, recordedBy, Tx.utc(confirmedAt),
                Tx.utc(confirmedAt));
        if (checkinId == null) return recordId;
        if (tpl.direct()) {
            jdbc.update("UPDATE checkins SET doctor_id = ?, exam_started_at = ?, symptoms = ?, prelim_diagnosis = ?, prelim_pulse = ?, "
                    + "prelim_blood_pressure = ?, medical_history = ? WHERE id = ?",
                    idOf(doctor), Tx.utc(confirmedAt.minusMillis(20 * MIN)), tpl.diagnosis(), tpl.diagnosis(), tpl.pulse(),
                    tpl.bloodPressure(), history, checkinId);
            return recordId;
        }
        jdbc.update("UPDATE checkins SET doctor_id = ?, exam_started_at = ?, symptoms = ?, prelim_diagnosis = ?, prelim_pulse = ?, "
                + "prelim_blood_pressure = ?, medical_history = ?, treatment_kinds = ?, treatment_order = ?, treatment_other = ?, ordered_at = ?, "
                + "technician_id = ?, report_acupuncture = ?, report_acupressure = ?, report_physio = ?, report_other = ?, treated_at = ? "
                + "WHERE id = ?",
                idOf(doctor), Tx.utc(confirmedAt.minusMillis(35 * MIN)), tpl.diagnosis(), tpl.diagnosis(),
                tpl.pulse(), tpl.bloodPressure(), history, String.join(",", kinds), "Điều trị theo chỉ định, theo dõi phản ứng của bệnh nhân.",
                otherKind ? tpl.other() : null, Tx.utc(confirmedAt.minusMillis(30 * MIN)),
                idOf(technician), tpl.acupuncture(), tpl.acupressure(), physioNote, otherNote,
                Tx.utc(confirmedAt.minusMillis(5 * MIN)), checkinId);
        return recordId;
    }

    /** Bác sĩ sửa lời khuyên của phiếu kết quả trong hạn 24 giờ: ghi lịch sử sửa như RecordService.updateRecord. */
    private void editAdvice(long recordId, String newAdvice) {
        Map<String, Object> rec = jdbc.queryForMap("SELECT advice, recorded_by, created_at FROM medical_records WHERE id = ?", recordId);
        User editor = users.findById(((Number) rec.get("recorded_by")).longValue()).orElse(null);
        Instant createdAt = ((java.time.LocalDateTime) toLocal(rec.get("created_at"))).toInstant(ZoneOffset.UTC);
        Instant editedAt = createdAt.plusMillis(90 * MIN);
        if (editedAt.isAfter(now())) editedAt = now();
        // Nội dung mẫu không có dấu ngoặc kép nên ghép chuỗi JSON trực tiếp được
        String changes = "{\"advice\": {\"from\": \"" + rec.get("advice") + "\", \"to\": \"" + newAdvice + "\"}}";
        jdbc.update("INSERT INTO medical_record_edits (medical_record_id, edited_by, edited_by_name, edited_at, changes) VALUES (?, ?, ?, ?, ?)",
                recordId, idOf(editor), editor == null ? null : editor.getFullName(), Tx.utc(editedAt), changes);
        jdbc.update("UPDATE medical_records SET advice = ?, updated_at = ? WHERE id = ?", newAdvice, Tx.utc(editedAt), recordId);
    }

    private static Object toLocal(Object value) {
        if (value instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        return value;
    }

    /** Lượt khám đã xong trong quá khứ: phiếu Đã hoàn thành, check-in, phiếu kết quả. Khung kín thì bỏ qua lượt này. */
    private Long pastVisit(Patient patient, User user, User staff, LocalDate date, String history) {
        return pastVisit(patient, user, staff, date, history, pick(RECORDS), null, false);
    }

    private Long pastVisit(Patient patient, User user, User staff, LocalDate date, String history, RecordTemplate tpl, LocalDate followUp,
            boolean forceOnline) {
        String start = freeSlot(date, List.of(pick(SLOTS)));
        boolean online = user != null && (forceOnline || rand() < 0.6);
        if (start == null) return null;
        Appt appt = makeAppt(patient, online ? user : null, online ? user : staff, date, start, tpl.service(),
                online ? "ONLINE" : "COUNTER", "COMPLETED", null, null);
        Instant checkInTime = plusMinutes(VnTime.slotInstant(date, start), between(-10, 20));
        Instant enteredAt = plusMinutes(checkInTime, between(5, 30));
        // Kết luận thẳng thì không ngồi chỗ điều trị
        long checkin = makeCheckin(appt, date, checkInTime, online ? "PRIORITY" : "NORMAL", "COMPLETED",
                tpl.direct() ? null : between(1, 5), tpl.direct() ? null : enteredAt, plusMinutes(enteredAt, between(20, 45)));
        return followUp == null ? makeRecord(appt, checkin, date, staff, tpl, history)
                : makeRecord(appt, checkin, date, staff, tpl, history, followUp);
    }

    /** Phiếu Chưa đến của ngày đã qua: hệ thống tự huỷ lúc 17:00 (AppointmentService.autoCancelNoShows). */
    private void noShow(Patient patient, User user, User staff, LocalDate date) {
        makeAppt(patient, user, user != null ? user : staff, date, pick(SLOTS), pick(SERVICES), user != null ? "ONLINE" : "COUNTER",
                "CANCELLED", null, new Cancel(NO_SHOW_REASON, null, VnTime.slotInstant(date, "17:00")));
    }

    /** Phiếu mẫu cho một người dùng demo, bỏ qua kiểm tra giờ. Có giữ chỗ trong bộ đếm khung giờ. */
    public void appointment(Patient patient, User user, User createdBy, LocalDate date, String start, String service, String source) {
        makeAppt(patient, user, createdBy, date, start, service, source, "BOOKED", now().minus(2, ChronoUnit.DAYS), null);
    }

    /** Chọn lần lượt trong danh sách; unique thì mỗi hồ sơ chỉ được chọn một lần trong ngày hôm nay. */
    private final class Picker {
        private final List<Who> list;
        private final Set<Long> used;
        private int i;

        Picker(List<Who> list, Set<Long> used) {
            this.list = list;
            this.used = used;
        }

        Who take(boolean unique) {
            for (int k = 0; k < list.size(); k++) {
                Who e = list.get(i++ % list.size());
                if (!unique || !used.contains(e.patient().getId())) {
                    if (unique) used.add(e.patient().getId());
                    return e;
                }
            }
            return list.get(i++ % list.size());
        }

        Who take() {
            return take(true);
        }
    }

    /** Tiền sử bác sĩ ghi lúc khám sơ bộ cho người đang trong lượt khám hôm nay (luân phiên, luôn có ít nhất một mục). */
    private static final List<String> VISIT_HISTORIES = List.of(
            "Cao huyết áp\nThuốc đang sử dụng",
            "Đái tháo đường",
            "Phẫu thuật, chấn thương\nDị ứng thuốc",
            "Hút thuốc, uống rượu bia\nTim mạch");
    private int visitHistoryTurn;

    /**
     * Khám sơ bộ xong (đủ mục bắt buộc, có tiền sử bệnh) và chỉ định điều trị: người Chờ điều trị, Đang điều trị, Chờ kết luận đều
     * đã qua bước này, nên màn kết luận hiện lại đủ phần khám sơ bộ.
     */
    private void ordered(long checkinId, User doctor, User technician, Instant examAt, Instant orderedAt) {
        String history = VISIT_HISTORIES.get(visitHistoryTurn++ % VISIT_HISTORIES.size());
        jdbc.update("UPDATE checkins SET doctor_id = ?, exam_started_at = ?, symptoms = ?, prelim_diagnosis = ?, prelim_pulse = ?, "
                + "prelim_blood_pressure = ?, medical_history = ?, treatment_kinds = ?, treatment_order = ?, ordered_at = ?, technician_id = ? "
                + "WHERE id = ?",
                idOf(doctor), Tx.utc(examAt), "Đau mỏi cổ vai gáy, cứng cổ khi quay đầu.", "Đau mỏi cổ vai gáy", "78", "130/80", history,
                "CHAM_CUU,XOA_BOP_BAM_HUYET", "Châm cứu vùng cổ vai, xoa bóp 20 phút", Tx.utc(orderedAt), idOf(technician), checkinId);
    }

    /**
     * Lịch trực mẫu giống thực tế: điền mọi ô của tuần trước và tuần này (tuần sau để trống). Mỗi ô có 1 tiếp tân, 1-2 bác sĩ
     * (thường 1), 3-5 kỹ thuật viên, xoay vòng theo thứ tự tài khoản. Ô của ca hiện tại luôn thiếu ít nhất một kỹ thuật viên
     * (khi có từ 2 người) để thử được việc lọc theo ca trực. Các lượt khám hôm nay chỉ dùng bác sĩ, kỹ thuật viên của ca làm
     * việc hôm nay (ca hiện tại; trước giờ làm là ca sáng, sau giờ làm là ca chiều).
     */
    private void dutyRoster(LocalDate today, Instant now, User receptionist) {
        List<User> staff = users.findAll().stream().filter(User::isActive).sorted(java.util.Comparator.comparing(User::getId)).toList();
        List<User> doctors = staff.stream().filter(u -> "DOCTOR".equals(u.getRole())).toList();
        List<User> technicians = staff.stream().filter(u -> "TECHNICIAN".equals(u.getRole())).toList();
        List<User> receptionists = staff.stream().filter(u -> "RECEPTIONIST".equals(u.getRole())).toList();
        if (receptionists.isEmpty() && receptionist != null) receptionists = List.of(receptionist);
        Shift current = Shift.at(now).orElse(null);
        Shift working = current != null ? current : VnTime.minutesOfDay(now) < 12 * 60 ? Shift.MORNING : Shift.AFTERNOON;
        List<User> todayDoctors = List.of();
        List<User> todayTechnicians = List.of();
        LocalDate monday = Shift.weekStart(today).minusDays(7);
        int k = 0;
        for (int d = 0; d < 14; d++) {
            LocalDate day = monday.plusDays(d);
            for (Shift shift : Shift.values()) {
                boolean isCurrent = day.equals(today) && shift == current;
                List<User> cellDoctors = rotate(doctors, k, k % 3 == 0 ? 2 : 1, false);
                List<User> cellTechnicians = rotate(technicians, k + 1, 3 + k % 3, isCurrent);
                dutyCell(day, shift, cellDoctors);
                dutyCell(day, shift, cellTechnicians);
                if (day.equals(today) && shift == working) {
                    todayDoctors = cellDoctors;
                    todayTechnicians = cellTechnicians;
                }
                if (!receptionists.isEmpty()) dutyCell(day, shift, List.of(receptionists.get(k % receptionists.size())));
                k++;
            }
        }
        // Lượt khám hôm nay xoay vòng trong người trực ca làm việc hôm nay
        if (!todayDoctors.isEmpty()) {
            this.doctors.clear();
            this.doctors.addAll(todayDoctors);
        }
        if (!todayTechnicians.isEmpty()) {
            this.technicians.clear();
            this.technicians.addAll(todayTechnicians);
        }
    }

    /** {@code want} người liên tiếp trong danh sách vòng tròn; ô ca hiện tại ({@code keepOneOut}) không lấy hết khi có từ 2 người. */
    private static List<User> rotate(List<User> all, int k, int want, boolean keepOneOut) {
        if (all.isEmpty()) return List.of();
        int n = Math.min(want, all.size());
        if (keepOneOut && all.size() >= 2) n = Math.min(n, all.size() - 1);
        List<User> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(all.get((k + i) % all.size()));
        return out;
    }

    private void dutyCell(LocalDate day, Shift shift, List<User> people) {
        for (User u : people) {
            jdbc.update("INSERT INTO duty_shifts (duty_date, shift, user_id, created_at) VALUES (?, ?, ?, UTC_TIMESTAMP(3))", day,
                    shift.name(), u.getId());
        }
    }

    public void seed(User receptionist) {
        state = 20261021;
        // Bean dùng lại giữa các lần seed (DB có thể vừa xoá và tạo lại): đọc lại tài khoản Bác sĩ, Kỹ thuật viên
        loadStaff();
        visitHistoryTurn = 0;
        Instant now = now();
        LocalDate today = VnTime.today(now);
        dutyRoster(today, now, receptionist);
        String cur = currentSlot(now);
        int curIdx = SLOTS.indexOf(cur);
        List<String> earlier = SLOTS.subList(0, Math.max(1, curIdx));
        List<String> later = SLOTS.subList(curIdx + 1, SLOTS.size()).isEmpty() ? List.of(cur)
                : SLOTS.subList(curIdx + 1, SLOTS.size());

        // ---------- Tài khoản người dùng và hồ sơ ----------
        List<Who> accounts = new ArrayList<>();
        for (int i = 0; i < ACCOUNTS; i++) {
            Person p = PEOPLE.get(i);
            String phone = "09080000" + String.format("%02d", i + 1);
            LocalDate dob = LocalDate.of(p.year(), between(1, 12), between(1, 28));
            String address = between(5, 220) + " " + pick(STREETS) + ", " + pick(WARDS);
            User user = new User();
            user.setPhone(phone);
            user.setFullName(p.fullName());
            user.setGender(p.gender());
            user.setDob(dob);
            user.setAddress(address);
            user.setRole("USER");
            user = users.save(user);
            Patient self = createPatient(new PatientInput(p.fullName(), dob, null, p.gender(), phone, address, null, null), user,
                    "BAN_THAN", user);
            accounts.add(new Who(self, user));
        }
        // Vài tài khoản có thêm hồ sơ người thân
        User u1 = accounts.get(1).user();
        User u2 = accounts.get(2).user();
        User u5 = accounts.get(5).user();
        accounts.add(new Who(createPatient(new PatientInput("Trương Thị Mỹ", null, 1950, "NU", u1.getPhone(), null, null, null), u1,
                "VO_CHONG", u1), u1));
        accounts.add(new Who(createPatient(new PatientInput("Huỳnh Văn Lợi", null, 1983, "NAM", "0908100200", null, null, null), u2,
                "CON", u2), u2));
        accounts.add(new Who(createPatient(new PatientInput("Phan Thị Lụa", null, 1932, "NU", u5.getPhone(), null, null, null), u5,
                "CHA_ME", u5), u5));
        accounts.add(new Who(createPatient(new PatientInput("Phan Văn Hiếu", null, 1990, "NAM", "0908100300", null, null, null), u5,
                "CON", u5), u5));

        // Hồ sơ do tiếp tân lập tại quầy (chỉ cần họ tên, năm sinh, số điện thoại)
        List<Patient> walkIns = new ArrayList<>();
        for (int i = 0; i < PEOPLE.size() - ACCOUNTS; i++) {
            Person p = PEOPLE.get(ACCOUNTS + i);
            String phone = "09070001" + String.format("%02d", i + 10);
            String address = rand() < 0.7 ? between(5, 220) + " " + pick(STREETS) + ", " + pick(WARDS) : null;
            walkIns.add(createPatient(new PatientInput(p.fullName(), null, p.year(), p.gender(), phone, address, null, null), null,
                    null, receptionist));
        }
        // Trùng số điện thoại với hồ sơ có sẵn: thử cảnh báo trùng khi lập hồ sơ mới
        String dupPhone = walkIns.get(0).getPhone();
        walkIns.add(createPatient(new PatientInput("Lý Văn Hoà", null, 1949, "NAM", dupPhone, null, null, null), null, null,
                receptionist));
        walkIns.add(createPatient(new PatientInput("Lý Thị Ngọc", null, 1952, "NU", "0907000199", null, null, null), null, null,
                receptionist));

        // Hồ sơ bị khoá: có lịch sử khám, không đặt lịch / check-in được nữa
        Patient locked = createPatient(new PatientInput("Nguyễn Văn Khoá", null, 1957, "NAM", "0907000177",
                "12 Bạch Đằng, " + WARDS.get(0), null, null), null, null, receptionist);

        // ---------- Lịch sử khám 2 tháng gần đây ----------
        List<Who> everyone = new ArrayList<>(accounts);
        for (Patient p : walkIns) everyone.add(new Who(p, null));
        List<Long> recordIds = new ArrayList<>();
        for (Who w : everyone) {
            if (rand() < 0.2) continue;
            String history = pick(HISTORIES);
            int visits = between(1, 4);
            Set<Integer> daySet = new HashSet<>();
            for (int k = 0; k < visits; k++) daySet.add(between(3, 60));
            List<Integer> days = new ArrayList<>(daySet);
            days.sort((a, b) -> b - a);
            for (int d : days) {
                Long id = pastVisit(w.patient(), w.user(), receptionist, today.minusDays(d), history);
                if (id != null) recordIds.add(id);
            }
            // Thỉnh thoảng có phiếu đã huỷ trong quá khứ: người dùng / tiếp tân huỷ, hoặc hệ thống tự huỷ vì không đến
            double r = rand();
            if (r < 0.2) {
                LocalDate d = today.minusDays(between(2, 40));
                User by = w.user() != null ? w.user() : receptionist;
                makeAppt(w.patient(), w.user(), by, d, pick(SLOTS), pick(SERVICES), w.user() != null ? "ONLINE" : "COUNTER",
                        "CANCELLED", null, new Cancel(pick(CANCEL_REASONS), by,
                                VnTime.slotInstant(d, "08:00").minus(1, ChronoUnit.DAYS)));
            } else if (r < 0.32) {
                noShow(w.patient(), w.user(), receptionist, today.minusDays(between(2, 40)));
            }
        }
        // Vài phiếu kết quả đã được bác sĩ sửa (có lịch sử sửa)
        for (int i = 0; i < recordIds.size(); i += 9) {
            editAdvice(recordIds.get(i), "Tập vận động nhẹ mỗi sáng 15 phút, giữ ấm vùng đau. Tái khám nếu đau tăng.");
        }
        for (int d : new int[] {45, 21}) pastVisit(locked, null, receptionist, today.minusDays(d), HISTORIES.get(0));
        jdbc.update("UPDATE patients SET is_locked = 1, locked_at = ? WHERE id = ?", Tx.utc(now.minus(3, ChronoUnit.DAYS)),
                locked.getId());

        // Phiếu đổi giờ: phiếu cũ bị huỷ, phiếu mới ghi phiếu cũ (tiếp tân đổi giờ giúp qua điện thoại)
        Who moved = accounts.get(3);
        LocalDate oldDate = today.plusDays(2);
        LocalDate newDate = today.plusDays(4);
        String newStart = freeSlot(newDate, List.of("14:00"));
        Appt old = makeAppt(moved.patient(), moved.user(), moved.user(), oldDate, "10:00", "CHAM_CUU", "ONLINE", "CANCELLED",
                now.minus(3, ChronoUnit.DAYS), new Cancel("Đổi giờ sang " + newStart + " ngày " + DMY.format(newDate), receptionist,
                        now.minus(1, ChronoUnit.DAYS)));
        makeAppt(moved.patient(), moved.user(), receptionist, newDate, newStart, "CHAM_CUU", "ONLINE", "BOOKED",
                now.minus(1, ChronoUnit.DAYS), null, old.id());

        // ---------- Hôm nay ----------
        // Mỗi người chỉ có một phiếu trong ngày hôm nay; các ngày tới thì không cần chặn
        Set<Long> usedToday = new HashSet<>();
        // Tài khoản bệnh nhân mẫu trước, để chắc chắn còn chỗ ở khung hiện tại
        mainAccount(receptionist, now, today, cur, later);
        // Khách đến trực tiếp (không tài khoản) và người đặt online lấy từ hai nhóm riêng
        Picker take = new Picker(walkIns.stream().map(p -> new Who(p, null)).toList(), usedToday);
        Picker takeOnline = new Picker(everyone.stream().filter(e -> e.user() != null).toList(), usedToday);

        // Đã khám xong sáng nay: phiếu Đã hoàn thành kèm phiếu kết quả (còn sửa được trong 24 giờ); phiếu đầu đã sửa một lần,
        // phiếu thứ tư bác sĩ kết luận thẳng
        for (int i = 0; i < 6; i++) {
            Who who = i % 2 == 1 ? take.take() : takeOnline.take();
            String start = freeSlot(today, earlier);
            RecordTemplate tpl = i == 3 ? RECORDS.get(RECORDS.size() - 2) : pick(RECORDS);
            Appt appt = todayAppt(who, receptionist, today, start, "COMPLETED", tpl.service(), null);
            Instant checkInTime = now.minusMillis((150 + i * 15L) * MIN);
            Instant enteredAt = plusMinutes(checkInTime, between(5, 20));
            long checkin = makeCheckin(appt, today, checkInTime, who.user() != null ? "PRIORITY" : "NORMAL", "COMPLETED",
                    tpl.direct() ? null : (i % 5) + 1, tpl.direct() ? null : enteredAt, plusMinutes(enteredAt, between(20, 40)));
            long recordId = makeRecord(appt, checkin, today, receptionist, tpl, pick(HISTORIES));
            if (i == 0) editAdvice(recordId, "Nghỉ ngơi 3 ngày, chườm ấm vùng vai gáy mỗi tối. Tái khám sau 1 tuần.");
        }

        // Người đã vào khám lấy khung liền trước để khung hiện tại còn chỗ cho người chờ nhóm ưu tiên
        List<String> inside = new ArrayList<>(earlier.subList(earlier.size() - 1, earlier.size()));
        inside.add(cur);

        // Chờ kết luận: kỹ thuật viên đã lưu báo cáo và trả chỗ, chờ bác sĩ lập phiếu kết quả
        for (int i = 0; i < 2; i++) {
            Who who = i == 0 ? takeOnline.take() : take.take();
            Appt appt = todayAppt(who, receptionist, today, freeSlot(today, inside), "IN_PROGRESS", "CHAM_CUU", null);
            long id = makeCheckin(appt, today, now.minusMillis((100 + i * 10L) * MIN), who.user() != null ? "PRIORITY" : "NORMAL",
                    "WAITING_CONCLUSION", null, now.minusMillis((60 + i * 10L) * MIN), null);
            ordered(id, nextDoctor(), nextTechnician(), now.minusMillis((85 + i * 10L) * MIN), now.minusMillis((70 + i * 10L) * MIN));
            jdbc.update("UPDATE checkins SET report_acupuncture = ?, report_acupressure = ?, report_note = ?, treated_at = ? WHERE id = ?",
                    "Châm cứu vùng cổ vai, lưu kim 20 phút.", "Xoa bóp vùng cổ vai 15 phút.",
                    i == 0 ? "Bệnh nhân hơi choáng khi rút kim, đã nghỉ 10 phút và ổn định." : null,
                    Tx.utc(now.minusMillis((15 + i * 10L) * MIN)), id);
        }

        // Đang điều trị: chỗ 1, 2, 4, 5 (chỗ 3 vừa trống)
        int[] seats = {1, 2, 4, 5};
        for (int i = 0; i < seats.length; i++) {
            Who who = i % 2 == 1 ? take.take() : takeOnline.take();
            Appt appt = todayAppt(who, receptionist, today, freeSlot(today, inside), "IN_PROGRESS", pick(SERVICES), null);
            long checkinId = makeCheckin(appt, today, now.minusMillis((45 + i * 8L) * MIN), who.user() != null ? "PRIORITY" : "NORMAL",
                    "IN_ROOM", seats[i], now.minusMillis((5 + i * 9L) * MIN), null);
            // Bác sĩ đã khám sơ bộ (đủ các mục bắt buộc), chỉ định và giao kỹ thuật viên
            ordered(checkinId, nextDoctor(), nextTechnician(), now.minusMillis((25 + i * 9L) * MIN), now.minusMillis((10 + i * 9L) * MIN));
        }

        // Chờ điều trị: bác sĩ đã chỉ định, chờ chỗ điều trị trống (chỗ 3) để kỹ thuật viên mời vào
        for (int i = 0; i < 2; i++) {
            Who who = i == 0 ? takeOnline.take() : take.take();
            Appt appt = todayAppt(who, receptionist, today, freeSlot(today, inside), "IN_PROGRESS", "XOA_BOP_BAM_HUYET", null);
            long id = makeCheckin(appt, today, now.minusMillis((35 + i * 6L) * MIN), who.user() != null ? "PRIORITY" : "NORMAL",
                    "WAITING_TREATMENT", null, null, null);
            ordered(id, nextDoctor(), nextTechnician(), now.minusMillis((20 + i * 5L) * MIN), now.minusMillis((8 + i * 4L) * MIN));
        }

        // Đang khám: mỗi bác sĩ đang khám sơ bộ một người
        for (int i = 0; i < Math.max(1, doctors.size()); i++) {
            Who who = i % 2 == 0 ? takeOnline.take() : take.take();
            Appt appt = todayAppt(who, receptionist, today, freeSlot(today, inside), "IN_PROGRESS", pick(SERVICES), null);
            long id = makeCheckin(appt, today, now.minusMillis((28 + i * 5L) * MIN), who.user() != null ? "PRIORITY" : "NORMAL",
                    "EXAMINING", null, null, null);
            User doctor = doctors.isEmpty() ? null : doctors.get(i);
            jdbc.update("UPDATE checkins SET doctor_id = ?, exam_started_at = ? WHERE id = ?", idOf(doctor),
                    Tx.utc(now.minusMillis((4 + i * 3L) * MIN)), id);
        }

        // Đang chờ: 3 người nhóm ưu tiên (đặt trước, đến đúng khung giờ), 3 người nhóm thường (khách đến trực tiếp)
        for (int i = 0; i < 6; i++) {
            boolean priority = i < 3;
            Who who = priority ? takeOnline.take() : take.take();
            // Nhóm ưu tiên phải đúng khung hiện tại; nhóm thường lấy khung nào còn chỗ
            List<String> preferred = new ArrayList<>();
            preferred.add(cur);
            if (!priority) {
                List<String> back = new ArrayList<>(earlier);
                java.util.Collections.reverse(back);
                preferred.addAll(back);
            }
            String start = freeSlot(today, preferred);
            Appt appt = todayAppt(priority ? who : new Who(who.patient(), null), receptionist, today, start, "CHECKED_IN",
                    pick(SERVICES), null);
            long ago = priority ? 30 - i * 8L : 40 - (i - 3) * 9L;
            // Hàng chờ khám chung: chưa có bác sĩ, bác sĩ nào gọi thì người đó khám
            makeCheckin(appt, today, now.minusMillis(ago * MIN), priority ? "PRIORITY" : "NORMAL", "WAITING", null, null, null);
        }

        // Chưa tới: các khung sau trong ngày, và hai người đặt khung trước nhưng chưa đến
        for (int i = 0; i < 7; i++) {
            Who who = i % 3 == 2 ? take.take() : takeOnline.take();
            String start = freeSlot(today, i < 2 ? earlier : later);
            if (start != null) todayAppt(who, receptionist, today, start, "BOOKED", pick(SERVICES), null);
        }

        // Đã huỷ hôm nay: một người tự huỷ trên web, một phiếu tiếp tân huỷ giúp qua điện thoại
        Who c1 = takeOnline.take();
        todayAppt(c1, receptionist, today, later.get(0), "CANCELLED", pick(SERVICES),
                new Cancel("Sức khoẻ không đi được", c1.user(), now.minusMillis(180 * MIN)));
        todayAppt(new Who(take.take().patient(), null), receptionist, today, later.get(later.size() - 1), "CANCELLED",
                pick(SERVICES), new Cancel("Gọi điện báo bận việc đột xuất", receptionist, now.minusMillis(90 * MIN)));

        // ---------- Các ngày tới ----------
        // Khung 9:00 ngày mai kín chỗ để thử "Đã đủ chỗ"
        LocalDate tomorrow = today.plusDays(1);
        while ("09:00".equals(freeSlot(tomorrow, List.of("09:00")))) {
            Who who = takeOnline.take(false);
            makeAppt(who.patient(), who.user(), who.user(), tomorrow, "09:00", pick(SERVICES), "ONLINE", "BOOKED", null, null);
        }
        for (int d = 1; d <= 7; d++) {
            LocalDate date = today.plusDays(d);
            int n = between(4, 7);
            for (int i = 0; i < n; i++) {
                Who who = rand() < 0.6 ? takeOnline.take(false) : new Who(take.take(false).patient(), null);
                String start = freeSlot(date, List.of(pick(SLOTS)));
                if (start == null) continue;
                makeAppt(who.patient(), who.user(), who.user() != null ? who.user() : receptionist, date, start, pick(SERVICES),
                        who.user() != null ? "ONLINE" : "COUNTER", "BOOKED", null, null);
            }
            if (d % 2 == 0) {
                Who who = takeOnline.take(false);
                makeAppt(who.patient(), who.user(), who.user(), date, pick(SLOTS), pick(SERVICES), "ONLINE", "CANCELLED", null,
                        new Cancel(pick(CANCEL_REASONS), who.user(), now.minusMillis(between(60, 1440) * MIN)));
            }
        }

        // Chỗ 3 trống và còn người chờ điều trị: tắt tự động mời để kỹ thuật viên / tiếp tân bấm "Mời người kế tiếp"
        settings.set(QueueService.AUTO_KEY, false);
    }

    /**
     * Tài khoản bệnh nhân mẫu {@value #MAIN_PHONE} với đủ tình huống người dùng gặp: hồ sơ bản thân và người thân (một hồ sơ
     * đã khoá), nhiều lần khám có phiếu kết quả (một phiếu đã sửa, một lần kết luận thẳng), phiếu đã đặt, phiếu hôm nay đã được
     * tiếp nhận, phiếu hôm nay chưa đến, phiếu tự huỷ, phiếu hệ thống tự huỷ vì không đến.
     */
    private void mainAccount(User receptionist, Instant now, LocalDate today, String cur, List<String> later) {
        String address = "25 Nguyễn Trãi, Phường Chợ Quán, TP. Hồ Chí Minh";
        User user = new User();
        user.setPhone(MAIN_PHONE);
        user.setFullName("Nguyễn Văn Minh");
        user.setGender("NAM");
        user.setDob(LocalDate.of(1965, 5, 14));
        user.setAddress(address);
        user.setRole("USER");
        user = users.save(user);
        Patient self = createPatient(new PatientInput(user.getFullName(), user.getDob(), null, "NAM", MAIN_PHONE, address, null, null),
                user, "BAN_THAN", user);
        Patient wife = createPatient(new PatientInput("Lê Thị Thanh", LocalDate.of(1968, 9, 2), null, "NU", MAIN_PHONE, address, null,
                null), user, "VO_CHONG", user);
        Patient son = createPatient(new PatientInput("Nguyễn Minh Khang", null, 1995, "NAM", "0987654322", null, null, null), user,
                "CON", user);
        Patient father = createPatient(new PatientInput("Nguyễn Văn Hậu", null, 1938, "NAM", MAIN_PHONE, address, null, null), user,
                "CHA_ME", user);

        String selfHistory = "Cao huyết áp\nThuốc đang sử dụng";
        // Bản thân: 4 lần khám; lần gần nhất hẹn tái khám đúng ngày phiếu sắp tới và đã được bác sĩ sửa lời khuyên
        LocalDate followUp = today.plusDays(6);
        pastVisit(self, user, receptionist, today.minusDays(50), selfHistory, RECORDS.get(0), null, true);
        pastVisit(self, user, receptionist, today.minusDays(36), selfHistory, RECORDS.get(1), null, true);
        pastVisit(self, user, receptionist, today.minusDays(21), selfHistory, RECORDS.get(2), null, true);
        Long last = pastVisit(self, user, receptionist, today.minusDays(8), selfHistory, RECORDS.get(0), followUp, true);
        if (last != null) editAdvice(last, "Châm cứu đủ liệu trình, tập xoay cổ nhẹ mỗi sáng. Tái khám đúng hẹn.");
        // Đã tự huỷ, và bị hệ thống tự huỷ vì không đến
        LocalDate d30 = today.minusDays(30);
        makeAppt(self, user, user, d30, "15:00", "CHAM_CUU", "ONLINE", "CANCELLED", null,
                new Cancel("Bận việc đột xuất", user, VnTime.slotInstant(d30, "08:00").minus(1, ChronoUnit.DAYS)));
        noShow(self, user, receptionist, today.minusDays(14));
        // Hôm nay: đã đến và được tiếp nhận, đang chờ khám (nhóm ưu tiên)
        Appt todayAppt = makeAppt(self, user, user, today, freeSlot(today, List.of(cur)), "CHAM_CUU", "ONLINE", "CHECKED_IN",
                now.minus(3, ChronoUnit.DAYS), null);
        makeCheckin(todayAppt, today, now.minusMillis(12 * MIN), "PRIORITY", "WAITING", null, null, null);
        // Phiếu tái khám đã đặt
        makeAppt(self, user, user, followUp, freeSlot(followUp, List.of("10:00")), "CHAM_CUU", "ONLINE", "BOOKED",
                now.minus(1, ChronoUnit.DAYS), null);

        // Vợ: 2 lần khám, một phiếu đã đặt
        String wifeHistory = "Đái tháo đường\nDị ứng thuốc";
        pastVisit(wife, user, receptionist, today.minusDays(40), wifeHistory, RECORDS.get(3), null, true);
        pastVisit(wife, user, receptionist, today.minusDays(12), wifeHistory, RECORDS.get(7), null, true);
        LocalDate d3 = today.plusDays(3);
        makeAppt(wife, user, user, d3, freeSlot(d3, List.of("08:00")), "VAT_LY_TRI_LIEU", "ONLINE", "BOOKED",
                now.minus(2, ChronoUnit.DAYS), null);

        // Con: một lần bác sĩ kết luận thẳng; hôm nay đã đặt khung sau, chưa đến
        pastVisit(son, user, receptionist, today.minusDays(25), null, RECORDS.get(RECORDS.size() - 2), null, true);
        makeAppt(son, user, user, today, freeSlot(today, later), "XOA_BOP_BAM_HUYET", "ONLINE", "BOOKED",
                now.minus(1, ChronoUnit.DAYS), null);

        // Cha: đã khám 2 lần rồi hồ sơ bị phòng khám khoá
        String fatherHistory = "Tim mạch\nPhẫu thuật, chấn thương";
        pastVisit(father, user, receptionist, today.minusDays(60), fatherHistory, RECORDS.get(5), null, true);
        pastVisit(father, user, receptionist, today.minusDays(45), fatherHistory, RECORDS.get(3), null, true);
        jdbc.update("UPDATE patients SET is_locked = 1, locked_at = ? WHERE id = ?", Tx.utc(now.minus(10, ChronoUnit.DAYS)),
                father.getId());
    }

    private Appt todayAppt(Who who, User receptionist, LocalDate today, String start, String status, String service, Cancel cancel) {
        boolean online = who.user() != null;
        // Khách đến trực tiếp được lập phiếu ngay trong ngày
        Instant createdAt = online ? null : now().minusMillis(between(60, 240) * MIN);
        return makeAppt(who.patient(), who.user(), online ? who.user() : receptionist, today, start, service,
                online ? "ONLINE" : "COUNTER", status, createdAt, cancel);
    }
}
