package com.npu.lms.service;

import com.npu.lms.entity.Book;
import com.npu.lms.entity.BookBatch;
import com.npu.lms.entity.PurchaseOrderItem;
import com.npu.lms.exception.CirculationConflictException;
import com.npu.lms.repository.BookBatchRepository;
import com.npu.lms.repository.BookRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

import static com.npu.lms.service.InventoryRules.*;

/** 手工、表格与采购共享入库事务，书目、批次与单册必须一同成功。 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class InventoryIntakeService {
    private final BookRepository books;
    private final BookBatchRepository batches;
    private final BookItemService items;
    private final ReservationAllocator allocator;

    public InventoryIntakeService(BookRepository books, BookBatchRepository batches,
                                  BookItemService items, ReservationAllocator allocator) {
        this.books = books;
        this.batches = batches;
        this.items = items;
        this.allocator = allocator;
    }

    public Book createBook(Book input) {
        validateNew(input);
        Book saved = books.save(input);
        if (saved.getStock() > 0) {
            addBatch(saved, saved.getStock(), saved.getSupplier(), saved.getPrice(), null);
            items.generateItemsForBook(saved);
        }
        return saved;
    }

    public int createBooks(List<Book> inputs) {
        inputs.stream().sorted(Comparator.comparing(Book::getIsbn, ISBN_ORDER)).forEach(this::createBook);
        return inputs.size();
    }

    /** 订单头已经上锁，每组包含同一书号的全部明细，每条明细独立记录批次。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void receive(String isbn, List<PurchaseOrderItem> lines, String supplier) {
        Book book = books.lockByIsbn(isbn).orElseGet(() -> {
            Book created = new Book();
            created.setIsbn(isbn);
            created.setTitle(lines.get(0).getTitle().strip());
            created.setAuthor("未知");
            created.setStatus("可借");
            return books.save(created);
        });
        int count = lines.stream().mapToInt(PurchaseOrderItem::getQuantity).sum();
        if (book.getStock() < 0 || book.getAvailable() < 0 || book.getAvailable() > book.getStock()
                || count <= 0 || count > MAX_COPIES || book.getStock() > Integer.MAX_VALUE - count) {
            throw new CirculationConflictException("库存数量异常，请核对后再验收");
        }
        book.setStock(book.getStock() + count);
        book.setAvailable(book.getAvailable() + count);
        allocator.allocateAvailable(book);
        for (PurchaseOrderItem line : lines) {
            if (line.getId() == null) {
                throw new CirculationConflictException("采购明细缺少来源编号");
            }
            addBatch(book, line.getQuantity(), supplier, line.getUnitPrice(), line.getId());
        }
        items.addItemsToBook(book, count);
    }

    private void addBatch(Book book, int quantity, String supplier, BigDecimal price, Long sourceLineId) {
        BookBatch batch = new BookBatch();
        batch.setBook(book);
        batch.setQuantity(quantity);
        batch.setSupplier(supplier);
        batch.setPrice(price);
        batch.setPurchaseOrderItemId(sourceLineId);
        batches.save(batch);
    }
}
