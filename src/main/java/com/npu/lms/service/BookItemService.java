package com.npu.lms.service;

import com.npu.lms.entity.Book;
import com.npu.lms.entity.BookItem;
import com.npu.lms.entity.Branch;
import com.npu.lms.exception.CirculationConflictException;
import com.npu.lms.repository.BookItemRepository;
import com.npu.lms.repository.BookRepository;
import com.npu.lms.repository.BranchRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.npu.lms.service.InventoryRules.ISBN_ORDER;
import static com.npu.lms.service.InventoryRules.MAX_COPIES;

/** 条码是编目快照，书目级借阅记录不能证明具体单册的在借、待取或在馆状态。 */
@Service
public class BookItemService {
    public static final String DEFAULT_SHELF_NO = "SHELF-A";

    private final BookItemRepository items;
    private final BranchRepository branches;
    private final BookRepository books;
    private final Clock clock;

    public BookItemService(BookItemRepository items, BranchRepository branches, BookRepository books, Clock clock) {
        this.items = items;
        this.branches = branches;
        this.books = books;
        this.clock = clock;
    }

    /** 只在新书事务中调用。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<BookItem> generateItemsForBook(Book book) {
        if (book.getStock() == 0) {
            return List.of();
        }
        return writeItems(book, 0, 0, book.getStock());
    }

    /** 调用者持有书目写锁，已将本次新增数量计入 stock。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<BookItem> addItemsToBook(Book book, int quantity) {
        if (quantity <= 0 || quantity > MAX_COPIES || quantity > book.getStock()) {
            throw new IllegalArgumentException("新增单册数量无效");
        }
        List<String> existing = items.barcodesForBook(book.getId());
        int oldStock = book.getStock() - quantity;
        if (existing.isEmpty()) {
            // 旧书从未登记单册。补录历史份额，不伪造对应采购批次或历史购入日期。
            return writeItems(book, 0, oldStock, quantity);
        }
        if (existing.size() != oldStock) {
            throw new CirculationConflictException("已有单册数与原库存不一致，请先盘点");
        }
        long highWater = 0;
        String prefix = barcodePrefix(book.getId());
        for (String barcode : existing) {
            if (barcode == null || !barcode.startsWith(prefix)) {
                throw new CirculationConflictException("历史条码格式无法识别，请先盘点");
            }
            String suffix = barcode.substring(prefix.length());
            if (!suffix.matches("[0-9]{3,10}")) {
                throw new CirculationConflictException("历史条码序号无效，请先盘点");
            }
            long sequence = Long.parseLong(suffix);
            if (sequence == 0 || (suffix.length() > 3 && suffix.startsWith("0"))) {
                throw new CirculationConflictException("历史条码序号无效，请先盘点");
            }
            highWater = Math.max(highWater, sequence);
        }
        return writeItems(book, highWater, 0, quantity);
    }

    /**
     * 仅回填从未登记过的书目。先读取标识，按验收相同的顺序锁书目，再检查是否已由其他事务补齐。
     * 不删旧条码，也不自动填补有部分记录的书目。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int syncAllBooks() {
        int created = 0;
        for (String isbn : books.missingItemIsbns().stream().sorted(ISBN_ORDER).toList()) {
            Book book = books.lockByIsbn(isbn).orElse(null);
            if (book != null && book.getStock() > 0 && items.countByBookId(book.getId()) == 0) {
                created = Math.addExact(created, writeItems(book, 0, book.getStock(), 0).size());
            }
        }
        return created;
    }

    private List<BookItem> writeItems(Book book, long last, int historical, int incoming) {
        if (book.getId() == null || historical < 0 || incoming < 0 || (long) historical + incoming > MAX_COPIES
                || last + historical + incoming > 9_999_999_999L) {
            throw new CirculationConflictException("单册数量或序号超出本次登记范围，请分批核实");
        }
        Branch branch = getDefaultBranch();
        LocalDateTime now = LocalDateTime.now(clock);
        String prefix = barcodePrefix(book.getId());
        List<BookItem> batch = new ArrayList<>(historical + incoming);
        for (int i = 1; i <= historical + incoming; i++) {
            BookItem copy = new BookItem();
            copy.setBook(book);
            copy.setBranch(branch);
            copy.setBarcode(prefix + String.format(Locale.ROOT, "%03d", last + i));
            copy.setShelfNo(DEFAULT_SHELF_NO);
            copy.setStatus(BookItem.STATUS_UNVERIFIED);
            if (i > historical) {
                copy.setAcquiredAt(now);
            }
            batch.add(copy);
        }
        return items.saveAll(batch);
    }

    public BookItem findByBarcode(String barcode) {
        return items.findByBarcode(barcode).orElse(null);
    }

    public List<BookItem> findByBookId(Long bookId) {
        return items.findByBookId(bookId);
    }

    public long countByBookAndStatus(Long bookId, String status) {
        return items.countByBookIdAndStatus(bookId, status);
    }

    private Branch getDefaultBranch() {
        return branches.findByCode("MAIN").orElseGet(() -> {
            Branch branch = new Branch();
            branch.setName("主馆");
            branch.setCode("MAIN");
            branch.setAddress("默认馆舍");
            return branches.save(branch);
        });
    }

    private String barcodePrefix(Long bookId) {
        return String.format(Locale.ROOT, "BC%06d-", bookId);
    }
}
