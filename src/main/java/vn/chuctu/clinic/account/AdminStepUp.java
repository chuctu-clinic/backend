package vn.chuctu.clinic.account;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.chuctu.clinic.auth.AuthService;
import vn.chuctu.clinic.auth.OtpService;
import vn.chuctu.clinic.auth.VerificationCode;
import vn.chuctu.clinic.common.AppProperties;
import vn.chuctu.clinic.common.Errors;
import vn.chuctu.clinic.common.Hmac;

/**
 * Xác nhận bằng mã email khi Quản trị viên đổi vai trò, sửa, khoá hay đặt lại mật khẩu của một Quản trị viên khác. Mã gửi
 * tới email của chính người thao tác và gắn với đúng một thao tác (loại, tài khoản đích, nội dung đã băm): lộ mã cũng không
 * làm được việc khác. Thao tác trên các vai trò còn lại, hay trên chính mình, không cần mã.
 */
@Component
public class AdminStepUp {

    static final String PURPOSE = "ADMIN_ACTION";
    static final String MISMATCH = "Mã này dùng cho thao tác khác. Cô chú bấm \"Gửi lại mã\" để nhận mã mới.";

    /**
     * challenge khác null: chưa làm gì, trả 202 kèm thông tin mã; null: được làm tiếp. used: mã vừa dùng (null nếu không cần
     * mã), để trả lại nếu thao tác thất bại.
     */
    public record Result(Map<String, Object> challenge, VerificationCode used) {
        /** Đã nhập đúng mã: được thao tác cả khi đích (vừa) là Quản trị viên. */
        public boolean confirmed() {
            return used != null;
        }
    }

    private static final Map<String, String> ACTION_LABELS = Map.of("ROLE", "đổi vai trò của", "UPDATE", "sửa thông tin của",
            "LOCK", "khoá", "RESET_PASSWORD", "đặt lại mật khẩu của");

    private static final Result PASS = new Result(null, null);

    private final OtpService otp;
    private final UserRepository users;
    private final AppProperties config;
    private final JsonMapper mapper;
    private final Clock clock;

    public AdminStepUp(OtpService otp, UserRepository users, AppProperties config, JsonMapper mapper, Clock clock) {
        this.otp = otp;
        this.users = users;
        this.config = config;
        this.mapper = mapper;
        this.clock = clock;
    }

    /**
     * @param action ROLE | UPDATE | LOCK | RESET_PASSWORD
     * @param payload nội dung đã kiểm của request, viết thành chuỗi (chỉ lưu bản băm)
     * @param code mã người thao tác nhập, null nếu chưa có
     */
    public Result check(User actor, long targetId, String action, String payload, String code) {
        User target = users.findById(targetId).orElseThrow(Errors::notFound);
        if (!"ADMIN".equals(target.getRole()) || target.getId().equals(actor.getId())) return PASS;

        String key = AuthService.staffCodeKey(actor);
        String hash = Hmac.sha256Hex(config.jwtSecret, action + ":" + targetId + ":" + payload);
        if (code == null || code.isEmpty()) {
            ObjectNode data = mapper.createObjectNode();
            data.put("action", action);
            data.put("targetId", String.valueOf(targetId));
            data.put("payloadHash", hash);
            String intro = "Bạn vừa yêu cầu " + ACTION_LABELS.getOrDefault(action, "thay đổi") + " tài khoản Quản trị viên "
                    + target.getFullName() + " tại Phòng khám Chúc Từ. Nhập mã để xác nhận đó là bạn.";
            Map<String, Object> out = new LinkedHashMap<>(otp.issue(key, PURPOSE, data, actor.getEmail(), intro));
            out.put("otpRequired", true);
            out.put("email", actor.getEmail());
            return new Result(out, null);
        }

        // Đối chiếu trước khi kiểm mã để mã của thao tác khác không tốn lượt nhập
        VerificationCode last = otp.lastCode(key, PURPOSE);
        Instant now = clock.instant();
        if (last != null && last.getUsedAt() == null && last.getExpiresAt().isAfter(now)) {
            Map<String, Object> data = last.getRegisterData();
            boolean same = data != null && Objects.equals(data.get("action"), action)
                    && Objects.equals(String.valueOf(data.get("targetId")), String.valueOf(targetId))
                    && Objects.equals(data.get("payloadHash"), hash);
            if (!same) throw Errors.badRequest(MISMATCH, null, "CODE_MISMATCH");
        }
        return new Result(null, otp.verify(key, PURPOSE, code));
    }

    /** Chạy thao tác sau khi đã qua bước mã; thao tác báo lỗi (trùng email, dữ liệu cũ...) thì trả lại mã để thử lại. */
    public <T> T run(Result check, java.util.function.Supplier<T> action) {
        try {
            return action.get();
        } catch (RuntimeException e) {
            if (check.used() != null) otp.release(check.used());
            throw e;
        }
    }
}
