package com.npu.lms.service;

import com.npu.lms.dto.CategoryStatsDTO;
import com.npu.lms.dto.StagnantBookDTO;
import com.npu.lms.entity.Book;
import com.npu.lms.exception.CirculationConflictException;
import com.npu.lms.exception.StaleBookException;
import com.npu.lms.repository.BookRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class BookService {
    private final BookRepository bookRepository;
    private final InventoryIntakeService intake;

    public BookService(BookRepository bookRepository, InventoryIntakeService intake) {
        this.bookRepository = bookRepository;
        this.intake = intake;
    }

    public Book findBookById(Long id) {
        return bookRepository.findById(id).orElse(null);
    }

    // 用于图书管理页面
    public List<Book> getAllBooks() {
        return bookRepository.findAll();
    }

    // --- 【P1 检索能力】分页 + 搜索 + 排序 + 分类分面 ---

    /** 分页大小上限，防止大响应拖垮接口 */
    public static final int MAX_PAGE_SIZE = 100;

    /** 允许排序的字段白名单，防止任意属性排序注入 */
    private static final Set<String> SORTABLE_FIELDS =
            Set.of("id", "title", "author", "isbn", "stock", "available", "category", "price", "publicationDate");

    /**
     * 分页检索图书：q 匹配书名/作者/ISBN，category 精确过滤，并强制分页上限。
     */
    public Page<Book> searchBooks(String q, String category, int page, int size, String sort) {
        Pageable pageable = buildPageable(page, size, sort);
        return bookRepository.searchBooks(trimToNull(q), trimToNull(category), pageable);
    }

    Pageable buildPageable(int page, int size, String sort) {
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.max(page, 0);
        return PageRequest.of(safePage, safeSize, parseSort(sort));
    }

    Sort parseSort(String sort) {
        if (sort == null || sort.isBlank()) {
            return Sort.by(Sort.Direction.ASC, "id");
        }
        String[] parts = sort.split(",", 3);
        String field = parts[0].trim();
        if (!SORTABLE_FIELDS.contains(field)) {
            field = "id";
        }
        Sort.Direction direction = (parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim()))
                ? Sort.Direction.DESC : Sort.Direction.ASC;
        Sort primary = Sort.by(direction, field);
        // Matching values still need a deterministic order between pages.
        return "id".equals(field) ? primary : primary.and(Sort.by("id"));
    }

    private String trimToNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        return s.trim();
    }

    public Book saveBook(Book book) {
        return intake.createBook(book);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteBook(Long id) {
        Book book = lockBook(id);
        if (book.getStock() != 0 || book.getAvailable() != 0 || bookRepository.countBooksWithHistory(id) > 0) {
            throw new CirculationConflictException("书目仍有库存或关联历史，不能删除");
        }
        bookRepository.delete(book);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Book updateBook(Long id, Book bookDetails, Long expectedVersion) {
        if (bookDetails == null || (bookDetails.getId() != null && !bookDetails.getId().equals(id))) {
            throw new IllegalArgumentException("书目编号不一致");
        }
        InventoryRules.validateDetails(bookDetails);
        Book book = lockBook(id);
        // Compare against the locked row, never bind a request value to the managed JPA version.
        // Clients predating versioned forms can still submit metadata without a version.
        if (expectedVersion != null && expectedVersion.longValue() != book.getVersion()) {
            throw new StaleBookException();
        }
        // 编辑表单可以带库存快照。只更新书目元数据，保留加锁后读取到的库存和可借量。
        book.setTitle(bookDetails.getTitle());
        book.setAuthor(bookDetails.getAuthor());
        book.setIsbn(bookDetails.getIsbn());
        book.setCategory(bookDetails.getCategory());
        book.setCover(bookDetails.getCover());
        book.setPublisher(bookDetails.getPublisher());
        book.setPublicationDate(bookDetails.getPublicationDate());
        book.setStatus(bookDetails.getStatus());
        book.setPrice(bookDetails.getPrice());
        book.setSupplier(bookDetails.getSupplier());
        book.setIntroduction(bookDetails.getIntroduction());

        return book;
    }
    // --- 【数据分析方法 (2 个)】 ---

    // 1. 图书分类占比
    public List<CategoryStatsDTO> getBookCategoryStats() {
        return bookRepository.getBookCategoryStats();
    }

    // 2. 滞销图书
    public List<StagnantBookDTO> getStagnantBooks() {
        // 定义“滞销”为 6 个月内未被借阅
        LocalDateTime sixMonthsAgo = LocalDateTime.now().minusMonths(6);
        // 返回 Top 10 滞销图书
        return bookRepository.findStagnantBooks(sixMonthsAgo, PageRequest.of(0, 10));
    }

    private Book lockBook(Long id) {
        return bookRepository.lockById(id).orElseThrow(() -> new CirculationConflictException("未找到图书"));
    }

    /** 文件预检在事务外进行。任何行失败时整批不写入，成功数在入库事务返回后计算。 */
    public Map<String, Object> importBooksFromExcel(MultipartFile file) {
        BookImportParser.Preview preview = BookImportParser.parse(file);
        List<String> errors = new ArrayList<>(preview.errors());
        if (!preview.candidates().isEmpty()) {
            var isbns = preview.candidates().stream().map(row -> row.book().getIsbn()).toList();
            var existing = new HashSet<String>();
            bookRepository.existingIsbns(isbns).forEach(isbn -> existing.add(InventoryRules.isbnKey(isbn)));
            for (var row : preview.candidates()) {
                if (existing.contains(InventoryRules.isbnKey(row.book().getIsbn()))) {
                    errors.add("第 " + row.row() + " 行：ISBN 已存在");
                }
            }
        }
        if (!errors.isEmpty()) {
            return Map.of("success", 0, "failed", preview.rows(), "errors", errors,
                    "message", "整批未导入。" + errors.get(0));
        }
        int inserted = intake.createBooks(preview.candidates().stream().map(BookImportParser.Candidate::book).toList());
        return Map.of("success", inserted, "failed", 0, "errors", List.of());
    }

    public List<Book> getLowStockBooks() {
        return bookRepository.findByAvailableLessThan(5);
    }
}
