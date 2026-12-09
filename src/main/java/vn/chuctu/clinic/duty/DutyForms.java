package vn.chuctu.clinic.duty;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import vn.chuctu.clinic.common.Body;

/** Đọc body của các yêu cầu lịch trực. */
public final class DutyForms {

    /** Mã nhân viên không đọc được: không khớp người nào nên service báo cùng lỗi với người không tồn tại. */
    private static final Long UNKNOWN = -1L;
    private static final Pattern ID = Pattern.compile("^[1-9]\\d{0,18}$");

    private DutyForms() {}

    /** Body của PUT ô lịch {userIds:[String]}: thiếu hoặc null là ô trống. */
    public record Cell(List<Long> userIds) {}

    public static Cell parseCell(JsonNode json) {
        Body body = Body.of(json);
        body.check();
        List<Long> ids = new ArrayList<>();
        JsonNode node = body.node("userIds");
        if (node != null && !node.isNull()) {
            if (!node.isArray()) {
                ids.add(UNKNOWN);
            } else {
                for (JsonNode item : node) ids.add(toId(item));
            }
        }
        return new Cell(ids);
    }

    private static Long toId(JsonNode item) {
        if (item.isString() && ID.matcher(item.stringValue()).matches()) {
            try {
                return Long.parseLong(item.stringValue());
            } catch (NumberFormatException e) {
                // quá lớn: coi như không tồn tại
            }
        }
        return UNKNOWN;
    }

    public static LocalDate parseWeek(JsonNode json) {
        Body body = Body.of(json);
        LocalDate week = body.requiredDate("week");
        body.check();
        return week;
    }
}
