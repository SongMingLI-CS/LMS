package com.npu.lms.service;

import com.npu.lms.dto.ActiveUserDTO;
import com.npu.lms.dto.OverdueUserDTO;
import com.npu.lms.dto.PeakTimeDTO;
import com.npu.lms.dto.PopularBookDTO;
import com.npu.lms.dto.RecordDTO;
import com.npu.lms.entity.Book;
import com.npu.lms.entity.BorrowRecord;
import com.npu.lms.entity.User;
import com.npu.lms.exception.CirculationConflictException;
import com.npu.lms.repository.BookRepository;
import com.npu.lms.repository.BorrowRecordRepository;
import com.npu.lms.repository.BorrowRecordRepository.RecordRef;
import com.npu.lms.repository.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import static com.npu.lms.service.CirculationRules.*;

@Service
// 每个写命令有独立的读已提交事务。先锁书目，再锁读者、记录，最后计数。
// 避免在外层可重复读事务开出的旧快照中，漏掉等待用户锁期间刚提交的借阅。
@Transactional(isolation = Isolation.READ_COMMITTED, propagation = Propagation.REQUIRES_NEW)
public class RecordService {
    private final BorrowRecordRepository recordRepository;
    private final BookRepository bookRepository;
    private final UserRepository userRepository;
    private final SystemConfigService configService;
    private final ReservationAllocator allocator;
    private final Clock clock;

    public RecordService(BorrowRecordRepository recordRepository, BookRepository bookRepository,
                         UserRepository userRepository, SystemConfigService configService,
                         ReservationAllocator allocator, Clock clock) {
        this.recordRepository = recordRepository;
        this.bookRepository = bookRepository;
        this.userRepository = userRepository;
        this.configService = configService;
        this.allocator = allocator;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<RecordDTO> getRecordsForUser(User user) {
        List<BorrowRecord> records = hasLibraryScope(user)
                ? recordRepository.findAll() : recordRepository.findByUserId(user.getId());
        return records.stream().map(RecordService::toDto).toList();
    }

    // Bound the synchronous IN query and the in-memory workbook for a filtered export.
    static final int MAX_EXPORT_SELECTION = 10_000;

    @Transactional(readOnly = true)
    public List<RecordDTO> recordsForExport(User actor, List<Long> ids, boolean mineOnly) {
        boolean library = hasLibraryScope(actor) && !mineOnly;
        if (ids == null || ids.isEmpty() || ids.size() > MAX_EXPORT_SELECTION
                || ids.stream().anyMatch(id -> id == null || id <= 0) || new HashSet<>(ids).size() != ids.size()) {
            throw new IllegalArgumentException("请提供 1 至 10000 条不重复的记录号");
        }
        var records = library ? recordRepository.findByIdIn(ids)
                : recordRepository.findByIdInAndUserId(ids, actor.getId());
        var byId = records.stream().collect(Collectors.toMap(BorrowRecord::getId, RecordService::toDto));
        // Do not distinguish inaccessible records from missing ones or download a partial result.
        if (byId.size() != ids.size() || !byId.keySet().containsAll(ids)) {
            throw new CirculationConflictException("记录范围已变化，请刷新列表后重试");
        }
        return ids.stream().map(byId::get).toList();
    }

    public RecordDTO borrowBook(Long bookId, User actor) {
        hasLibraryScope(actor);
        Book book = lockBook(bookId);
        User reader = lockReader(actor.getId());
        hasLibraryScope(reader);
        Optional<BorrowRecord> active = activeRecord(bookId, reader.getId());
        if (active.isPresent()) {
            if (AWAITING_PICKUP.equals(active.get().getStatus())) {
                return pickup(active.get());
            }
            throw new CirculationConflictException("您已借阅或预约此书");
        }

        if (!canBorrowFreely(book)) {
            throw new CirculationConflictException("图书已借完或仍有读者排队");
        }
        checkQuota(reader);
        allocator.allocateAvailable(book);
        if (book.getAvailable() <= 0) {
            throw new CirculationConflictException("尚无可借库存");
        }
        BorrowRecord loan = new BorrowRecord();
        loan.setBook(book);
        loan.setUser(reader);
        startLoan(loan, LocalDateTime.now(clock));
        book.setAvailable(book.getAvailable() - 1);
        return toDto(recordRepository.save(loan));
    }

    public RecordDTO reserveBook(Long bookId, User actor) {
        hasLibraryScope(actor);
        Book book = lockBook(bookId);
        User reader = lockReader(actor.getId());
        hasLibraryScope(reader);
        if (activeRecord(bookId, reader.getId()).isPresent()) {
            throw new CirculationConflictException("您已借阅或预约此书");
        }
        if (canBorrowFreely(book)) {
            throw new CirculationConflictException("该书尚有库存，请直接借阅");
        }
        allocator.allocateAvailable(book);
        BorrowRecord reservation = new BorrowRecord();
        reservation.setBook(book);
        reservation.setUser(reader);
        reservation.setBorrowTime(LocalDateTime.now(clock));
        reservation.setStatus(RESERVED);
        return toDto(recordRepository.save(reservation));
    }

    public RecordDTO pickupBook(Long recordId, User actor) {
        BorrowRecord record = lockOwnedRecord(recordId, actor);
        requireStatus(record, AWAITING_PICKUP);
        verifyOnlyActive(record);
        return pickup(record);
    }

    private RecordDTO pickup(BorrowRecord record) {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate expiry = record.getReservationExpiryDate();
        if (expiry == null || expiry.isBefore(now.toLocalDate())) {
            throw new CirculationConflictException("保留期限已过或缺失，无法取书");
        }
        checkQuota(record.getUser());
        startLoan(record, now);
        return toDto(record);
    }

    private void startLoan(BorrowRecord loan, LocalDateTime now) {
        LocalDate due = deadlineAfter(now.toLocalDate(), configService.getLoanPeriodDays());
        loan.setBorrowTime(now);
        loan.setDueDate(due);
        loan.setReservationExpiryDate(null);
        loan.setStatus(BORROWED);
    }

    private boolean canBorrowFreely(Book book) {
        return book.getAvailable() > 0
                && book.getAvailable() > recordRepository.eligibleQueueSize(book.getId());
    }

    private void checkQuota(User reader) {
        long current = recordRepository.countByUserIdAndStatus(reader.getId(), BORROWED);
        if (current >= configService.getMaxBorrowLimit()) {
            throw new CirculationConflictException("已达到最大借阅数量，请先归还其他图书");
        }
    }

    public RecordDTO renewBook(Long recordId, User actor) {
        BorrowRecord loan = lockOwnedRecord(recordId, actor);
        requireStatus(loan, BORROWED);
        verifyOnlyActive(loan);
        if (loan.getDueDate() == null || loan.getDueDate().isBefore(LocalDate.now(clock))) {
            throw new CirculationConflictException("应还日期已过或缺失，无法续借");
        }
        if (loan.getRenewalCount() >= configService.getMaxRenewalLimit()) {
            throw new CirculationConflictException("已达到最大续借次数");
        }
        loan.setDueDate(deadlineAfter(loan.getDueDate(), configService.getLoanPeriodDays()));
        loan.setRenewalCount(loan.getRenewalCount() + 1);
        return toDto(loan);
    }

    public RecordDTO processReservation(Long reservationId, User staff) {
        requireStaff(staff);
        BorrowRecord reservation = lockRecord(locate(reservationId), false);
        allocator.allocateRequested(reservation.getBook(), reservation);
        return toDto(reservation);
    }

    public RecordDTO returnBook(Long recordId, User staff) {
        requireStaff(staff);
        return completeReturn(lockRecord(locate(recordId), false));
    }

    /** 旧终端只允许唯一命中。即使某个用户名对应的用户没有借这本书，也不能忽略数字歧义。 */
    public RecordDTO returnBook(String bookIdentifier, String userId, User staff) {
        requireStaff(staff);
        if (bookIdentifier == null || bookIdentifier.isBlank()) {
            throw new IllegalArgumentException("请输入图书编号或 ISBN");
        }
        String input = bookIdentifier.strip();
        List<Book> books = bookRepository.lockReturnCandidates(numericId(input), input, input.replace("-", ""));
        if (books.size() != 1) {
            throw new CirculationConflictException("无法唯一确定图书，请按借阅记录号归还");
        }
        Long readerId = null;
        if (userId != null && !userId.isBlank()) {
            String reader = userId.strip();
            List<User> users = userRepository.lockReturnCandidates(numericId(reader), reader);
            if (users.size() != 1) {
                throw new CirculationConflictException("无法唯一确定读者，请按借阅记录号归还");
            }
            readerId = users.get(0).getId();
        }
        List<RecordRef> candidates = recordRepository.returnCandidates(books.get(0).getId(), readerId, PageRequest.of(0, 2));
        if (candidates.size() != 1) {
            throw new CirculationConflictException("无法唯一确定借阅记录，请按借阅记录号归还");
        }
        RecordRef ref = candidates.get(0);
        if (readerId == null) {
            lockReader(ref.getUserId());
        }
        return completeReturn(verifyAndLock(ref));
    }

    private static Long numericId(String text) {
        if (!text.matches("[0-9]+")) {
            return null;
        }
        try {
            return Long.valueOf(text);
        } catch (NumberFormatException ignored) {
            return null; // 较长的用户名或书号不能当作数据库主键。
        }
    }

    private RecordDTO completeReturn(BorrowRecord loan) {
        requireStatus(loan, BORROWED);
        LocalDateTime now = LocalDateTime.now(clock);
        loan.setStatus(RETURNED);
        loan.setReturnTime(now);
        allocator.releaseOne(loan.getBook(), now.toLocalDate());
        return toDto(loan);
    }

    /** 每个候选从调度服务单独进入事务，重复触发时只释放一次。 */
    public boolean expireOne(Long recordId, LocalDate cutoff) {
        Optional<RecordRef> location = recordRepository.locate(recordId);
        if (location.isEmpty()) {
            return false;
        }
        BorrowRecord record = lockRecord(location.get(), false);
        boolean held = AWAITING_PICKUP.equals(record.getStatus());
        boolean overdue = held && record.getReservationExpiryDate() != null
                && record.getReservationExpiryDate().isBefore(cutoff);
        boolean disabled = record.getUser().isDisabled() && (held || RESERVED.equals(record.getStatus()));
        if (!overdue && !disabled) {
            return false;
        }
        record.setStatus(EXPIRED);
        record.setReservationExpiryDate(null);
        // 仅待取实际占用一册，普通排队结束不会增加公共库存。
        if (held) {
            allocator.releaseOne(record.getBook(), LocalDate.now(clock));
        }
        return true;
    }

    private Optional<BorrowRecord> activeRecord(Long bookId, Long readerId) {
        return singleActive(recordRepository.activeForReader(bookId, readerId, PageRequest.of(0, 2)));
    }

    private void verifyOnlyActive(BorrowRecord record) {
        if (activeRecord(record.getBook().getId(), record.getUser().getId())
                .filter(active -> active.getId().equals(record.getId())).isEmpty()) {
            throw new CirculationConflictException("流通记录已变化，请刷新后重试");
        }
    }

    private Book lockBook(Long id) {
        return bookRepository.lockById(requireId(id))
                .orElseThrow(() -> new CirculationConflictException("未找到图书"));
    }

    private User lockReader(Long id) {
        return userRepository.lockAccountById(id)
                .orElseThrow(() -> new CirculationConflictException("未找到读者"));
    }

    private RecordRef locate(Long id) {
        return recordRepository.locate(requireId(id))
                .orElseThrow(() -> new CirculationConflictException("未找到流通记录"));
    }

    private BorrowRecord lockOwnedRecord(Long id, User actor) {
        hasLibraryScope(actor);
        RecordRef ref = locate(id);
        if (!actor.getId().equals(ref.getUserId())) {
            throw new AccessDeniedException("只能操作本人的流通记录");
        }
        return lockRecord(ref, true);
    }

    private BorrowRecord lockRecord(RecordRef ref, boolean selfService) {
        lockBook(ref.getBookId());
        User reader = lockReader(ref.getUserId());
        if (selfService) {
            hasLibraryScope(reader);
        }
        return verifyAndLock(ref);
    }

    private BorrowRecord verifyAndLock(RecordRef ref) {
        BorrowRecord record = recordRepository.lockById(ref.getId())
                .orElseThrow(() -> new CirculationConflictException("记录已变化，请刷新后重试"));
        if (!ref.getBookId().equals(record.getBook().getId()) || !ref.getUserId().equals(record.getUser().getId())) {
            throw new CirculationConflictException("记录归属已变化，请刷新后重试");
        }
        return record;
    }

    private static RecordDTO toDto(BorrowRecord record) {
        RecordDTO dto = new RecordDTO();
        Book book = record.getBook();
        User reader = record.getUser();
        dto.setId(record.getId());
        dto.setBookId(book == null ? null : book.getId());
        dto.setBookTitle(book == null ? "图书已删除" : book.getTitle());
        dto.setUserId(reader == null ? null : reader.getId());
        dto.setUserName(reader == null ? "未知用户" : reader.getName());
        dto.setStatus(record.getStatus());
        dto.setBorrowTime(record.getBorrowTime());
        dto.setBorrowDate(record.getBorrowTime() == null ? null : record.getBorrowTime().toLocalDate());
        dto.setDueDate(record.getDueDate());
        dto.setReturnDate(record.getReturnTime() == null ? null : record.getReturnTime().toLocalDate());
        dto.setRenewalCount(record.getRenewalCount());
        dto.setReservationExpiryDate(record.getReservationExpiryDate());
        return dto;
    }

    // --- 【数据分析方法】 ---

    // 7. 热门图书 Top 5
    @Transactional(readOnly = true)
    public List<PopularBookDTO> getTopPopularBooks() {
        return recordRepository.findTop5PopularBooks(PageRequest.of(0, 5));
    }

    // 8. 活跃读者 Top 5
    @Transactional(readOnly = true)
    public List<ActiveUserDTO> getTopActiveUsers() {
        return recordRepository.findTop5ActiveUsers(PageRequest.of(0, 5));
    }

    // 9. 借阅高峰时段
    @Transactional(readOnly = true)
    public List<PeakTimeDTO> getPeakBorrowingTimes() {
        List<Object[]> results = recordRepository.getPeakBorrowingTimesNative();

        // 核心修正：使用 Number 进行安全的类型转换
        return results.stream()
                .map(result -> new PeakTimeDTO(
                        (String) result[0],              // hourSlot
                        ((Number) result[1]).longValue() // count (避免 ClassCastException)
                ))
                .collect(Collectors.toList());
    }

    // 10. 逾期读者
    @Transactional(readOnly = true)
    public List<OverdueUserDTO> getOverdueUsers() {
        return recordRepository.findOverdueUsers();
    }
}
