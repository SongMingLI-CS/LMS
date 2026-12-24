package com.npu.lms.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.npu.lms.dto.RecordDTO;
import com.npu.lms.entity.Book;
import com.npu.lms.entity.BorrowRecord;
import com.npu.lms.entity.User;
import com.npu.lms.exception.CirculationConflictException;
import com.npu.lms.repository.BookRepository;
import com.npu.lms.repository.BorrowRecordRepository;
import com.npu.lms.repository.BorrowRecordRepository.RecordRef;
import com.npu.lms.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CirculationCommandTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-01T15:59:59Z"), ZoneId.of("Asia/Shanghai"));
    private static final LocalDate TODAY = LocalDate.now(CLOCK);
    private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);
    private static final PageRequest ONE = PageRequest.of(0, 1);
    private static final PageRequest TWO = PageRequest.of(0, 2);

    private final BorrowRecordRepository records = mock(BorrowRecordRepository.class);
    private final BookRepository books = mock(BookRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final SystemConfigService config = mock(SystemConfigService.class);
    private final ReservationAllocator allocator = new ReservationAllocator(records, config, CLOCK);
    private final RecordService service = new RecordService(records, books, users, config, allocator, CLOCK);
    private final Book book = new Book();
    private final User reader = user(3, "ROLE_USER");
    private final User other = user(4, "USER");
    private final User staff = user(5, "ROLE_ADMIN");

    @BeforeEach
    void fixture() {
        book.setId(2L);
        book.setStock(2);
        book.setTitle("流通测试书");
        book.setSupplier("internal-only");
        when(books.lockById(2L)).thenReturn(Optional.of(book));
        when(users.lockAccountById(3L)).thenReturn(Optional.of(reader));
        when(users.lockAccountById(4L)).thenReturn(Optional.of(other));
        when(config.getMaxBorrowLimit()).thenReturn(5);
        when(config.getLoanPeriodDays()).thenReturn(30);
        when(config.getMaxRenewalLimit()).thenReturn(1);
        when(config.getReservationExpiryDays()).thenReturn(7);
        when(records.save(any(BorrowRecord.class))).thenAnswer(call -> {
            BorrowRecord row = call.getArgument(0);
            row.setId(111L);
            return row;
        });
    }

    private static User user(long id, String role) {
        User result = new User();
        result.setId(id);
        result.setRole(role);
        result.setVerified(true);
        result.setName("读者" + id);
        result.setUsername("internal-only");
        result.setEmail("synthetic@example.invalid");
        return result;
    }

    private BorrowRecord row(long id, String status, User owner) {
        BorrowRecord record = new BorrowRecord();
        record.setId(id);
        record.setStatus(status);
        record.setBook(book);
        record.setUser(owner);
        record.setBorrowTime(NOW.minusDays(1));
        RecordRef ref = mock(RecordRef.class);
        when(ref.getId()).thenReturn(id);
        when(ref.getBookId()).thenReturn(2L);
        when(ref.getUserId()).thenReturn(owner.getId());
        when(records.locate(id)).thenReturn(Optional.of(ref));
        when(records.lockById(id)).thenReturn(Optional.of(record));
        when(records.activeForReader(2L, owner.getId(), TWO)).thenReturn(List.of(record));
        return record;
    }

    @Test
    void ordinaryLoanChecksLockedUserAndReturnsOnlyFlatFields() {
        book.setAvailable(1);
        RecordDTO dto = service.borrowBook(2L, reader);
        assertThat(book.getAvailable()).isZero();
        assertThat(dto.getStatus()).isEqualTo("borrowed");
        assertThat(dto.getBorrowTime()).isEqualTo(NOW);
        assertThat(dto.getBorrowDate()).isEqualTo(TODAY);
        assertThat(dto.getDueDate()).isEqualTo(TODAY.plusDays(30));
        var order = inOrder(books, users, records);
        order.verify(books).lockById(2L);
        order.verify(users).lockAccountById(3L);
        order.verify(records).countByUserIdAndStatus(3L, "borrowed");
        order.verify(records).save(any(BorrowRecord.class));
        var json = new ObjectMapper().findAndRegisterModules().valueToTree(dto);
        var fields = new ArrayList<String>();
        json.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("id", "userId", "userName", "bookId", "bookTitle", "borrowDate",
                "borrowTime", "dueDate", "returnDate", "reservationExpiryDate", "renewalCount", "status");
        assertThat(json.toString()).doesNotContain("internal-only", "example.invalid");
    }

    @Test
    void surplusStockIsOfferedToOlderQueueBeforeOrdinaryLoan() {
        book.setAvailable(2);
        BorrowRecord first = row(10, "reserved", other);
        when(records.countByBookIdAndStatus(2L, "reserved")).thenReturn(1L);
        when(records.lockQueue(2L, TWO)).thenReturn(List.of(first));
        assertThat(service.borrowBook(2L, reader).getStatus()).isEqualTo("borrowed");
        assertThat(first.getStatus()).isEqualTo("awaiting_pickup");
        assertThat(first.getReservationExpiryDate()).isEqualTo(TODAY.plusDays(7));
        assertThat(book.getAvailable()).isZero();
    }

    @Test
    void noQueueJumpOrDoubleDecrementForLastCopy() {
        book.setAvailable(1);
        BorrowRecord first = row(10, "reserved", other);
        when(records.countByBookIdAndStatus(2L, "reserved")).thenReturn(1L);
        when(records.lockQueue(2L, ONE)).thenReturn(List.of(first));
        assertThatThrownBy(() -> service.borrowBook(2L, reader)).isInstanceOf(CirculationConflictException.class);
        assertThat(book.getAvailable()).isOne();
        assertThat(service.reserveBook(2L, reader).getStatus()).isEqualTo("reserved");
        assertThat(first.getStatus()).isEqualTo("awaiting_pickup");
        assertThat(book.getAvailable()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"borrowed", "reserved", "awaiting_pickup"})
    void sameReaderCannotJoinTwice(String status) {
        row(10, status, reader);
        assertThatThrownBy(() -> service.reserveBook(2L, reader)).isInstanceOf(CirculationConflictException.class);
        verify(records, never()).save(any());
    }

    @Test
    void duplicateActiveRowsRequireReconciliation() {
        BorrowRecord a = row(10, "borrowed", reader);
        BorrowRecord b = row(11, "awaiting_pickup", reader);
        b.setReservationExpiryDate(TODAY);
        when(records.activeForReader(2L, 3L, TWO)).thenReturn(List.of(a, b));
        assertThatThrownBy(() -> service.pickupBook(11L, reader)).isInstanceOf(CirculationConflictException.class);
        assertThatThrownBy(() -> service.borrowBook(2L, reader)).isInstanceOf(CirculationConflictException.class);
        assertThat(b.getStatus()).isEqualTo("awaiting_pickup");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void cutoffDayPickupWorksAtZeroAvailabilityWithBothRoutes(boolean explicit) {
        BorrowRecord hold = row(10, "awaiting_pickup", reader);
        hold.setReservationExpiryDate(TODAY);
        RecordDTO dto = explicit ? service.pickupBook(10L, reader) : service.borrowBook(2L, reader);
        assertThat(dto.getId()).isEqualTo(10L);
        assertThat(dto.getStatus()).isEqualTo("borrowed");
        assertThat(dto.getReservationExpiryDate()).isNull();
        assertThat(dto.getBorrowTime()).isEqualTo(NOW);
        assertThat(dto.getDueDate()).isEqualTo(TODAY.plusDays(30));
        assertThat(book.getAvailable()).isZero();
        assertThatThrownBy(() -> service.pickupBook(10L, reader)).isInstanceOf(CirculationConflictException.class);
        verify(records, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void expiredOrUndatedCannotBeTakenEvenIfPublicInventoryAppears(boolean missing) {
        BorrowRecord hold = row(10, "awaiting_pickup", reader);
        if (!missing) {
            hold.setReservationExpiryDate(TODAY.minusDays(1));
        }
        book.setAvailable(1);
        assertThatThrownBy(() -> service.pickupBook(10L, reader)).isInstanceOf(CirculationConflictException.class);
        assertThatThrownBy(() -> service.borrowBook(2L, reader)).isInstanceOf(CirculationConflictException.class);
        assertThat(hold.getStatus()).isEqualTo("awaiting_pickup");
        assertThat(book.getAvailable()).isOne();
        verify(records, never()).save(any());
    }

    @Test
    void quotaAppliesToOrdinaryLoansAndPickupsWithoutLosingTheHold() {
        book.setAvailable(1);
        when(records.countByUserIdAndStatus(3L, "borrowed")).thenReturn(5L);
        assertThatThrownBy(() -> service.borrowBook(2L, reader)).isInstanceOf(CirculationConflictException.class);
        BorrowRecord hold = row(10, "awaiting_pickup", reader);
        hold.setReservationExpiryDate(TODAY);
        assertThatThrownBy(() -> service.pickupBook(10L, reader)).isInstanceOf(CirculationConflictException.class);
        assertThatThrownBy(() -> service.borrowBook(2L, reader)).isInstanceOf(CirculationConflictException.class);
        assertThat(hold.getReservationExpiryDate()).isEqualTo(TODAY);
        assertThat(hold.getStatus()).isEqualTo("awaiting_pickup");
        assertThat(book.getAvailable()).isOne();
    }

    @Test
    void ownershipAndStaffAuthorityAreCheckedInsideService() {
        row(10, "awaiting_pickup", other);
        assertThatThrownBy(() -> service.pickupBook(10L, reader)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.renewBook(10L, staff)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.returnBook(10L, reader)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.returnBook("2", null, reader)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.processReservation(10L, reader)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(books, users);
    }

    @Test
    void newlyDisabledReaderCannotUseOldAuthenticationButStaffMayReturn() {
        User disabled = user(3, "DISABLED");
        when(users.lockAccountById(3L)).thenReturn(Optional.of(disabled));
        row(10, "borrowed", disabled);
        assertThatThrownBy(() -> service.borrowBook(2L, reader)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.reserveBook(2L, reader)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.pickupBook(10L, reader)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.renewBook(10L, reader)).isInstanceOf(AccessDeniedException.class);
        assertThat(service.returnBook(10L, staff).getStatus()).isEqualTo("returned");
        assertThat(book.getAvailable()).isOne();
    }

    @Test
    void exactReturnIsStableAcrossRetriesAndDoesNotTouchTheOtherLoan() {
        BorrowRecord selected = row(10, "borrowed", other);
        BorrowRecord untouched = row(11, "borrowed", reader);
        RecordDTO response = service.returnBook(10L, staff);
        assertThat(response.getReturnDate()).isEqualTo(TODAY);
        assertThat(response.getUserId()).isEqualTo(4L);
        assertThat(selected.getReturnTime()).isEqualTo(NOW);
        assertThatThrownBy(() -> service.returnBook(10L, staff)).isInstanceOf(CirculationConflictException.class);
        assertThat(untouched.getStatus()).isEqualTo("borrowed");
        assertThat(untouched.getReturnTime()).isNull();
        assertThat(book.getAvailable()).isOne();
        verify(records, times(1)).lockQueue(2L, ONE);
        verify(records, never()).lockById(11L);
    }

    @Test
    void legacyRejectsBookReaderAndLoanAmbiguityWithoutWriting() {
        BorrowRecord a = row(10, "borrowed", reader);
        BorrowRecord b = row(11, "borrowed", other);
        var refs = List.of(records.locate(10L).orElseThrow(), records.locate(11L).orElseThrow());
        when(books.lockReturnCandidates(2L, "2", "2")).thenReturn(List.of(book, new Book()));
        assertThatThrownBy(() -> service.returnBook("2", null, staff)).isInstanceOf(CirculationConflictException.class);
        when(books.lockReturnCandidates(2L, "2", "2")).thenReturn(List.of(book));
        when(users.lockReturnCandidates(3L, "3")).thenReturn(List.of(reader, other));
        assertThatThrownBy(() -> service.returnBook("2", "3", staff)).isInstanceOf(CirculationConflictException.class);
        when(records.returnCandidates(2L, null, TWO)).thenReturn(refs);
        assertThatThrownBy(() -> service.returnBook("2", " ", staff)).isInstanceOf(CirculationConflictException.class);
        assertThat(a.getStatus()).isEqualTo("borrowed");
        assertThat(b.getStatus()).isEqualTo("borrowed");
        assertThat(book.getAvailable()).isZero();
        verify(records, never()).lockById(any());
        verify(records, never()).save(any());
        verify(books, never()).save(any());
    }

    @Test
    void unambiguousLegacyIsbnAndUserCanStillBeReturned() {
        row(10, "borrowed", reader);
        var ref = records.locate(10L).orElseThrow();
        when(books.lockReturnCandidates(null, "978-7-11", "978711")).thenReturn(List.of(book));
        when(users.lockReturnCandidates(null, "example")).thenReturn(List.of(reader));
        when(records.returnCandidates(2L, 3L, TWO)).thenReturn(List.of(ref));
        assertThat(service.returnBook("978-7-11", "example", staff).getId()).isEqualTo(10L);
        assertThat(book.getAvailable()).isOne();
    }

    @Test
    void processReservationOnlyAllocatesQueueHeadAndDoesNotStartALoan() {
        book.setAvailable(1);
        BorrowRecord first = row(10, "reserved", reader);
        BorrowRecord second = row(11, "reserved", other);
        when(records.lockQueue(2L, ONE)).thenReturn(List.of(first));
        assertThatThrownBy(() -> service.processReservation(11L, staff)).isInstanceOf(CirculationConflictException.class);
        assertThat(second.getStatus()).isEqualTo("reserved");
        assertThat(book.getAvailable()).isOne();
        RecordDTO response = service.processReservation(10L, staff);
        assertThat(response.getStatus()).isEqualTo("awaiting_pickup");
        assertThat(response.getReservationExpiryDate()).isEqualTo(TODAY.plusDays(7));
        assertThat(response.getDueDate()).isNull();
        assertThat(response.getBorrowTime()).isEqualTo(NOW.minusDays(1));
        assertThat(book.getAvailable()).isZero();
        assertThatThrownBy(() -> service.processReservation(10L, staff)).isInstanceOf(CirculationConflictException.class);
        verify(records, never()).countByUserIdAndStatus(any(), any());
    }

    @Test
    void ordinaryReturnAndExpirationUseSameDeadlineAndTransferTheSameSingleCopy() {
        row(10, "borrowed", reader);
        BorrowRecord next = row(11, "reserved", other);
        when(records.lockQueue(2L, ONE)).thenReturn(List.of(next));
        service.returnBook(10L, staff);
        assertThat(next.getReservationExpiryDate()).isEqualTo(TODAY.plusDays(7));
        assertThat(next.getStatus()).isEqualTo("awaiting_pickup");
        assertThat(book.getAvailable()).isZero();

        assertThat(service.expireOne(11L, TODAY)).isFalse();
        next.setReservationExpiryDate(TODAY);
        assertThat(service.expireOne(11L, TODAY)).isFalse();
        next.setReservationExpiryDate(TODAY.minusDays(1));
        BorrowRecord later = row(12, "reserved", reader);
        when(records.lockQueue(2L, ONE)).thenReturn(List.of(later));
        assertThat(service.expireOne(11L, TODAY)).isTrue();
        assertThat(service.expireOne(11L, TODAY)).isFalse();
        assertThat(next.getStatus()).isEqualTo("expired");
        assertThat(later.getStatus()).isEqualTo("awaiting_pickup");
        assertThat(later.getReservationExpiryDate()).isEqualTo(TODAY.plusDays(7));
        assertThat(book.getAvailable()).isZero();
    }

    @Test
    void expiryWithoutQueueReleasesOnceAndDoesNotNeedConfiguration() {
        BorrowRecord expired = row(10, "awaiting_pickup", reader);
        expired.setReservationExpiryDate(TODAY.minusDays(1));
        assertThat(service.expireOne(10L, TODAY)).isTrue();
        assertThat(service.expireOne(10L, TODAY)).isFalse();
        assertThat(book.getAvailable()).isOne();
        verify(config, never()).getReservationExpiryDays();
    }

    @ParameterizedTest
    @ValueSource(strings = {"returned", "expired", "reserved", "awaiting_pickup", "unexpected"})
    void nonBorrowedRecordsCannotBeRenewed(String status) {
        BorrowRecord record = row(10, status, reader);
        assertThatThrownBy(() -> service.renewBook(10L, reader)).isInstanceOf(CirculationConflictException.class);
        assertThat(record.getRenewalCount()).isZero();
        assertThat(record.getDueDate()).isNull();
    }

    @Test
    void renewalChecksTheExistingDueDateAgainstMysqlDateRange() {
        BorrowRecord loan = row(10, "borrowed", reader);
        LocalDate last = LocalDate.of(9999, 12, 31);
        loan.setDueDate(last.minusDays(29));
        assertThatThrownBy(() -> service.renewBook(10L, reader)).isInstanceOf(CirculationConflictException.class);
        assertThat(loan.getDueDate()).isEqualTo(last.minusDays(29));
        assertThat(loan.getRenewalCount()).isZero();
        loan.setDueDate(last.minusDays(30));
        assertThat(service.renewBook(10L, reader).getDueDate()).isEqualTo(last);
    }

    @Test
    void renewalChecksDueDateAndLimitAndExtendsFromOriginalDate() {
        BorrowRecord record = row(10, "borrowed", reader);
        assertThatThrownBy(() -> service.renewBook(10L, reader)).isInstanceOf(CirculationConflictException.class);
        record.setDueDate(TODAY.minusDays(1));
        assertThatThrownBy(() -> service.renewBook(10L, reader)).isInstanceOf(CirculationConflictException.class);
        record.setDueDate(TODAY.plusDays(5));
        RecordDTO response = service.renewBook(10L, reader);
        assertThat(response.getRenewalCount()).isOne();
        assertThat(response.getDueDate()).isEqualTo(TODAY.plusDays(35));
        assertThatThrownBy(() -> service.renewBook(10L, reader)).isInstanceOf(CirculationConflictException.class);
        assertThat(record.getDueDate()).isEqualTo(TODAY.plusDays(35));
    }
}
