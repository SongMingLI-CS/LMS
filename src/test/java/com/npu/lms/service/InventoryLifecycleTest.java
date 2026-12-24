package com.npu.lms.service;

import com.npu.lms.entity.Book;
import com.npu.lms.entity.BookBatch;
import com.npu.lms.entity.BookItem;
import com.npu.lms.entity.BorrowRecord;
import com.npu.lms.entity.Branch;
import com.npu.lms.entity.PurchaseOrder;
import com.npu.lms.entity.PurchaseOrderItem;
import com.npu.lms.entity.Supplier;
import com.npu.lms.entity.User;
import com.npu.lms.exception.CirculationConflictException;
import com.npu.lms.repository.BookBatchRepository;
import com.npu.lms.repository.BookItemRepository;
import com.npu.lms.repository.BookRepository;
import com.npu.lms.repository.BorrowRecordRepository;
import com.npu.lms.repository.BranchRepository;
import com.npu.lms.repository.PurchaseOrderRepository;
import com.npu.lms.repository.SupplierRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class InventoryLifecycleTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-05T10:00:00Z"), ZoneOffset.UTC);
    private final BookRepository books = mock(BookRepository.class);
    private final BookItemRepository copies = mock(BookItemRepository.class);
    private final BookBatchRepository batches = mock(BookBatchRepository.class);
    private final PurchaseOrderRepository orders = mock(PurchaseOrderRepository.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final BorrowRecordRepository records = mock(BorrowRecordRepository.class);
    private final SystemConfigService config = mock(SystemConfigService.class);
    private final BookItemService catalog = new BookItemService(copies, branches, books, CLOCK);
    private final InventoryIntakeService intake = new InventoryIntakeService(books, batches, catalog,
            new ReservationAllocator(records, config, CLOCK));
    private final PurchaseOrderService service = new PurchaseOrderService(orders, mock(SupplierRepository.class), intake);
    private final List<BookItem> registered = new ArrayList<>();
    private final PurchaseOrder order = new PurchaseOrder();

    @BeforeEach
    void setup() {
        order.setId(7L);
        order.setStatus(PurchaseOrder.STATUS_DRAFT);
        var supplier = new Supplier();
        supplier.setName("书商");
        order.setSupplier(supplier);
        when(orders.lockById(7L)).thenReturn(Optional.of(order));
        when(branches.findByCode("MAIN")).thenReturn(Optional.of(new Branch()));
        when(config.getReservationExpiryDays()).thenReturn(7);
        when(copies.saveAll(anyList())).thenAnswer(call -> {
            List<BookItem> additions = call.getArgument(0);
            registered.addAll(additions);
            return additions;
        });
    }

    private void line(long id, String isbn, int qty) {
        var line = new PurchaseOrderItem();
        line.setPurchaseOrder(order);
        line.setId(id);
        line.setTitle("新书");
        line.setIsbn(isbn);
        line.setQuantity(qty);
        line.setUnitPrice(new BigDecimal("12.50"));
        order.getItems().add(line);
    }

    private Book existing(long id, String isbn, int stock, int available) {
        Book book = new Book();
        book.setId(id);
        book.setIsbn(isbn);
        book.setStock(stock);
        book.setAvailable(available);
        when(books.lockByIsbn(isbn)).thenReturn(Optional.of(book));
        return book;
    }

    @Test
    void legacyCatalogMissingAllItemsGetsSnapshotsAndOnlyOneNewBatchAndHold() {
        Book book = existing(2, "001", 3, 0);
        line(10, "001", 1);

        var reservation = new BorrowRecord();
        User reader = new User();
        reader.setId(19L);
        reservation.setId(9L);
        reservation.setBook(book);
        reservation.setUser(reader);
        reservation.setBorrowTime(LocalDateTime.now(CLOCK).minusHours(1));
        reservation.setStatus("reserved");
        when(records.lockQueue(2L, PageRequest.of(0, 1))).thenReturn(List.of(reservation));
        when(records.activeForReader(2L, 19L, PageRequest.of(0, 2))).thenReturn(List.of(reservation));

        assertThat(service.receiveOrder(7L).getStatus()).isEqualTo("received");

        assertThat(book.getStock()).isEqualTo(4);
        assertThat(book.getAvailable()).isZero();
        assertThat(reservation.getStatus()).isEqualTo("awaiting_pickup");
        assertThat(reservation.getReservationExpiryDate()).isEqualTo(LocalDate.now(CLOCK).plusDays(7));
        assertThat(registered).hasSize(4).extracting(BookItem::getBarcode)
                .containsExactly("BC000002-001", "BC000002-002", "BC000002-003", "BC000002-004");
        assertThat(registered.subList(0, 3)).allSatisfy(copy -> assertThat(copy.getAcquiredAt()).isNull());
        assertThat(registered.get(3).getAcquiredAt()).isEqualTo(LocalDateTime.now(CLOCK));
        assertThat(registered).allSatisfy(copy -> assertThat(copy.getStatus()).isEqualTo("unverified"));
        verify(batches).save(argThat(batch -> batch.getQuantity() == 1 && batch.getPurchaseOrderItemId() == 10L));

        assertThatThrownBy(() -> service.receiveOrder(7L)).isInstanceOf(CirculationConflictException.class);
        assertThatThrownBy(() -> service.cancelOrder(7L)).isInstanceOf(CirculationConflictException.class);
        verify(orders, times(3)).lockById(7L);
        verify(books).lockByIsbn("001");
        verify(copies).saveAll(anyList());
        assertThat(book.getStock()).isEqualTo(4);
    }

    @Test
    void cancellationAndReceiptSerializeOnSameHead() {
        line(10, "001", 1);
        assertThat(service.cancelOrder(7L).getStatus()).isEqualTo("cancelled");
        assertThatThrownBy(() -> service.receiveOrder(7L)).isInstanceOf(CirculationConflictException.class);
        assertThatThrownBy(() -> service.cancelOrder(7L)).isInstanceOf(CirculationConflictException.class);
        verify(orders, times(3)).lockById(7L);
        verifyNoInteractions(books, copies, batches, records);
    }

    @Test
    void locksIsbnsInOrderAndPreservesOneBatchPerSourceLine() {
        Book second = existing(4, "B", 0, 0);
        Book first = existing(5, "A", 0, 0);
        line(42, "B", 1);
        line(43, " A ", 1);
        line(41, "A", 2);

        service.receiveOrder(7L);

        var locks = inOrder(orders, books);
        locks.verify(orders).lockById(7L);
        locks.verify(books).lockByIsbn("A");
        locks.verify(books).lockByIsbn("B");
        verify(books, times(2)).lockByIsbn(any());
        assertThat(first.getStock()).isEqualTo(3);
        assertThat(second.getStock()).isEqualTo(1);
        assertThat(registered).hasSize(4);
        var capture = ArgumentCaptor.forClass(BookBatch.class);
        verify(batches, times(3)).save(capture.capture());
        assertThat(capture.getAllValues()).extracting(BookBatch::getPurchaseOrderItemId)
                .containsExactly(41L, 43L, 42L);
        assertThat(capture.getAllValues()).extracting(BookBatch::getQuantity).containsExactly(2, 1, 1);
    }

    @Test
    void invalidLegacyDraftFailsBeforeFirstWrite() {
        line(41, "A", 1);
        line(42, "B", -1);
        assertThatThrownBy(() -> service.receiveOrder(7L)).isInstanceOf(IllegalArgumentException.class);
        assertThat(order.getStatus()).isEqualTo("draft");
        verifyNoInteractions(books, batches, copies);
    }

    @Test
    void overflowingStockNeverWrapsOrCreatesBatch() {
        Book book = existing(2, "001", Integer.MAX_VALUE, 0);
        line(10, "001", 1);
        assertThatThrownBy(() -> service.receiveOrder(7L)).isInstanceOf(CirculationConflictException.class);
        assertThat(book.getStock()).isEqualTo(Integer.MAX_VALUE);
        assertThat(order.getStatus()).isEqualTo("draft");
        verifyNoInteractions(copies, batches, records);
    }

    @Test
    void syncRechecksAfterLockSoConcurrentSyncOrPurchaseCannotDuplicate() {
        existing(4, "B", 1, 1);
        existing(5, "A", 2, 2);
        when(books.missingItemIsbns()).thenReturn(List.of("B", "A"));
        when(copies.countByBookId(5L)).thenReturn(0L, 2L);
        when(copies.countByBookId(4L)).thenReturn(1L);

        assertThat(catalog.syncAllBooks()).isEqualTo(2);
        assertThat(catalog.syncAllBooks()).isZero();
        assertThat(registered).hasSize(2).allSatisfy(copy -> assertThat(copy.getAcquiredAt()).isNull());
        var locks = inOrder(books, copies);
        locks.verify(books).lockByIsbn("A");
        locks.verify(copies).countByBookId(5L);
        locks.verify(books).lockByIsbn("B");
        locks.verify(copies).countByBookId(4L);
        verify(copies).saveAll(anyList());
        verifyNoInteractions(batches);
    }

    @Test
    void appendUsesLargestExistingSuffixNotTheNumberOfRows() {
        Book book = existing(2, "001", 3, 2);
        when(copies.barcodesForBook(2L)).thenReturn(List.of("BC000002-004", "BC000002-001"));
        assertThat(catalog.addItemsToBook(book, 1)).extracting(BookItem::getBarcode)
                .containsExactly("BC000002-005");
    }

    @Test
    void doesNotInventOrDeletePartiallyRegisteredItems() {
        Book book = existing(2, "001", 4, 2);
        when(copies.barcodesForBook(2L)).thenReturn(List.of("BC000002-003"));
        assertThatThrownBy(() -> catalog.addItemsToBook(book, 1)).isInstanceOf(CirculationConflictException.class);
        verify(copies, never()).saveAll(anyList());
        verify(copies, never()).deleteAll();
    }

    @Test
    void nonCanonicalHistoricalLabelsMustBeCheckedByStaff() {
        Book book = existing(2, "001", 2, 2);
        when(copies.barcodesForBook(2L)).thenReturn(List.of("BC000002-000"));
        assertThatThrownBy(() -> catalog.addItemsToBook(book, 1)).isInstanceOf(CirculationConflictException.class);
        verify(copies, never()).saveAll(anyList());
    }

    @Test
    void zeroInventoryDoesNotAuthorizeDeletingHistory() {
        Book book = existing(2, "001", 0, 0);
        when(books.lockById(2L)).thenReturn(Optional.of(book));
        when(books.countBooksWithHistory(2L)).thenReturn(1L);
        BookService catalogService = new BookService(books, intake);
        assertThatThrownBy(() -> catalogService.deleteBook(2L)).isInstanceOf(CirculationConflictException.class);
        verify(books, never()).delete(any());
    }
}
