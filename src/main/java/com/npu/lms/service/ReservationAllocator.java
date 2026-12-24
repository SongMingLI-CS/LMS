package com.npu.lms.service;

import com.npu.lms.entity.Book;
import com.npu.lms.entity.BorrowRecord;
import com.npu.lms.exception.CirculationConflictException;
import com.npu.lms.repository.BorrowRecordRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import static com.npu.lms.service.CirculationRules.*;

/**
 * 分配时只改变保留量，不占用读者的借阅额度。调用者已在同一事务中锁定书目。
 * 使用 JPA 托管对象，提交时统一写入，事务中不提前提交库存。
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ReservationAllocator {
    private final BorrowRecordRepository records;
    private final SystemConfigService config;
    private final Clock clock;

    public ReservationAllocator(BorrowRecordRepository records, SystemConfigService config, Clock clock) {
        this.records = records;
        this.config = config;
        this.clock = clock;
    }

    /** 采购或补货已将新增份额计入 available，先依次保留给队列，再开放剩余份额。 */
    public int allocateAvailable(Book book) {
        if (book.getAvailable() <= 0) {
            return 0;
        }
        List<BorrowRecord> pending = records.lockQueue(book.getId(), PageRequest.of(0, book.getAvailable()));
        if (!pending.isEmpty()) {
            LocalDate expiry = deadline(LocalDate.now(clock));
            for (BorrowRecord record : pending) {
                assign(record, expiry);
            }
            book.setAvailable(book.getAvailable() - pending.size());
        }
        return pending.size();
    }

    /** 柜台处理一条明确的队首预约。 */
    void allocateRequested(Book book, BorrowRecord reservation) {
        requireStatus(reservation, RESERVED);
        if (book.getAvailable() <= 0) {
            throw new CirculationConflictException("库存不足，尚不能分配待取");
        }
        List<BorrowRecord> pending = records.lockQueue(book.getId(), PageRequest.of(0, 1));
        if (pending.isEmpty() || !reservation.getId().equals(pending.get(0).getId())) {
            throw new CirculationConflictException("请按预约顺序处理队首记录");
        }
        assign(reservation, deadline(LocalDate.now(clock)));
        book.setAvailable(book.getAvailable() - 1);
    }

    /** 归还和过期释放尚未计入 available，优先直接交接一册。 */
    void releaseOne(Book book, LocalDate today) {
        List<BorrowRecord> pending = records.lockQueue(book.getId(), PageRequest.of(0, 1));
        if (!pending.isEmpty()) {
            assign(pending.get(0), deadline(today));
        } else {
            if (book.getAvailable() >= book.getStock()) {
                throw new CirculationConflictException("库存数量异常，请核对后再操作");
            }
            book.setAvailable(book.getAvailable() + 1);
        }
    }

    private LocalDate deadline(LocalDate today) {
        return today.plusDays(positiveDays(config.getReservationExpiryDays()));
    }

    private void assign(BorrowRecord reservation, LocalDate expiry) {
        requireStatus(reservation, RESERVED);
        if (reservation.getBorrowTime() == null) {
            throw new CirculationConflictException("预约时间缺失，请核实排队顺序");
        }
        BorrowRecord active = singleActive(records.activeForReader(reservation.getBook().getId(),
                reservation.getUser().getId(), PageRequest.of(0, 2)))
                .orElseThrow(() -> new CirculationConflictException("预约状态已变化，请刷新后重试"));
        if (!reservation.getId().equals(active.getId())) {
            throw new CirculationConflictException("预约记录不一致，请联系馆员核对");
        }
        reservation.setStatus(AWAITING_PICKUP);
        reservation.setReservationExpiryDate(expiry);
    }
}
