package com.npu.lms.service;

import com.npu.lms.repository.BorrowRecordRepository;
import com.npu.lms.repository.BorrowRecordRepository.ExpiredRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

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

    // 不开启整批事务。按截止日、主键稳定推进，失败项下次重试，不能阻塞后续候选。
    @Scheduled(cron = "0 0 1 * * ?")
    public void cleanupExpiredReservations() {
        LocalDate cutoff = LocalDate.now(clock);
        LocalDate after = null;
        long afterId = 0;
        int released = 0;
        int failed = 0;
        int skipped = 0;
        while (true) {
            List<ExpiredRef> page = records.expiredPage(cutoff, after, afterId, PageRequest.of(0, PAGE_SIZE));
            for (ExpiredRef candidate : page) {
                try {
                    if (service.expireOne(candidate.getId(), cutoff)) {
                        released++;
                    } else {
                        skipped++;
                    }
                } catch (RuntimeException ex) {
                    failed++;
                    log.warn("预约释放失败，下轮将重试。记录号={}，异常类型={}", candidate.getId(), ex.getClass().getSimpleName());
                }
                after = candidate.getExpiry();
                afterId = candidate.getId();
            }
            if (page.size() < PAGE_SIZE) {
                break;
            }
        }
        log.info("预约清理完成，已释放={}，已跳过={}，失败={}", released, skipped, failed);
    }
}
