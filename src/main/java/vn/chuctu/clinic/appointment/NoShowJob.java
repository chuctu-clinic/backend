package vn.chuctu.clinic.appointment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.chuctu.clinic.common.BusinessClock;

/**
 * Tự huỷ phiếu không đến (cancelNoShows của index.js) lúc 17:00 và lượt đã check-in mà chưa xong lúc 19:00: chạy ngay khi khởi
 * động để huỷ bù phiếu bị bỏ sót lúc server tắt, rồi mỗi phút một lần. Test đặt clinic.no-show-job.enabled=false nên bean này không tồn tại và không chạy.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "clinic.no-show-job.enabled", havingValue = "true", matchIfMissing = true)
public class NoShowJob {

    private static final Logger log = LoggerFactory.getLogger(NoShowJob.class);

    private final AppointmentService appointments;
    private final BusinessClock businessClock;
    /**
     * Bản demo tạo lại dữ liệu mỗi lần khởi động với các lượt đang khám dở của hôm nay: không tự huỷ lượt chưa xong, kẻo mở demo
     * sau 19:00 là mất hết hàng đợi mẫu.
     */
    private final boolean demo;

    public NoShowJob(AppointmentService appointments, BusinessClock businessClock, Environment env) {
        this.appointments = appointments;
        this.businessClock = businessClock;
        this.demo = env.acceptsProfiles(Profiles.of("demo"));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        run();
    }

    @Scheduled(initialDelay = 60000, fixedDelay = 60000)
    public void run() {
        try {
            int n = appointments.autoCancelNoShows(businessClock.now());
            if (n > 0) log.info("[Tự huỷ] {} phiếu khám không đến đã chuyển sang Đã huỷ.", n);
            int m = demo ? 0 : appointments.autoCancelUnfinished(businessClock.now());
            if (m > 0) log.info("[Tự huỷ] {} lượt khám chưa xong trong ngày đã chuyển sang Đã huỷ.", m);
        } catch (RuntimeException e) {
            log.error("[Tự huỷ] Lỗi: {}", e.getMessage());
        }
    }
}
