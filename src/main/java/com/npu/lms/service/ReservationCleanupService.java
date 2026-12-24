package com.npu.lms.service;

import com.npu.lms.repository.BorrowRecordRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

@Service
public class ReservationCleanupService {
    private static final Logger log = LoggerFactory.getLogger(ReservationCleanupService.class);
    private static final int PAGE_SIZE = 100;

    private final BorrowRecordRepository records;
    private final RecordService service;
    private final Clock clock;

    public ReservationCleanupService(BorrowRecordRepository records, RecordService service, Clock clock) {
        this.records = records;
        this.service = service;
        this.clock = clock;
    }

    // 账号事务提交、释放用户锁后才申请书目锁。回滚时不触发。
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void accountDisabled(UserService.AccountDisabled event) {
        cleanup(event.userId());
    }

    // 日常过期与停用后的遗留记录共用补扫，包含没有截止日的历史待取。
    @Scheduled(cron = "0 0 1 * * ?")
    public void cleanupExpiredReservations() {
        cleanup(null);
    }

    // 不开启整批事务。按主键稳定推进，失败项下次重试，不能阻塞后续候选。
    private void cleanup(Long userId) {
        LocalDate cutoff = LocalDate.now(clock);
        long afterId = 0;
        int released = 0;
        int failed = 0;
        int skipped = 0;
        while (true) {
            List<Long> page = records.cleanupPage(cutoff, userId, afterId, PageRequest.of(0, PAGE_SIZE));
            for (Long id : page) {
                try {
                    if (service.expireOne(id, cutoff)) {
                        released++;
                    } else {
                        skipped++;
                    }
                } catch (RuntimeException ex) {
                    failed++;
                    log.warn("预约释放失败，下轮将重试。记录号={}，异常类型={}", id, ex.getClass().getSimpleName());
                }
                afterId = id;
            }
            if (page.size() < PAGE_SIZE) {
                break;
            }
        }
        log.info("预约清理完成，已结束={}，已跳过={}，失败={}", released, skipped, failed);
    }
}
