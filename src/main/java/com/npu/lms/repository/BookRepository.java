package com.npu.lms.repository;

import com.npu.lms.dto.CategoryStatsDTO;
import com.npu.lms.dto.StagnantBookDTO; // 1. 引入新 DTO
import com.npu.lms.entity.Book;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable; // 引入 Pageable
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param; // 引入 Param
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Collection;
import java.time.LocalDateTime; // 引入 LocalDateTime
import java.util.Optional; // 【新增】确保导入 Optional

@Repository
public interface BookRepository extends JpaRepository<Book, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Book b where b.id = :id")
    Optional<Book> lockById(@Param("id") Long id);

    // 旧归还入口没有标识类型。同一个数字命中不同 ISBN 和主键时，不能擅自选择。
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Book b where b.id = :id or b.isbn = :isbn or b.isbn = :compact order by b.id")
    List<Book> lockReturnCandidates(@Param("id") Long id, @Param("isbn") String isbn,
                                    @Param("compact") String compact);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Book b where b.isbn = :isbn")
    Optional<Book> lockByIsbn(@Param("isbn") String isbn);

    @Query("select b.isbn from Book b where b.isbn in :isbns")
    List<String> existingIsbns(@Param("isbns") Collection<String> isbns);

    @Query("""
            select b.isbn from Book b where b.stock > 0
              and not exists (select i.id from BookItem i where i.book.id = b.id)
            """)
    List<String> missingItemIsbns();

    @Query("""
            select count(b) from Book b where b.id = :id and (
              exists (select r.id from BorrowRecord r where r.book.id = b.id)
              or exists (select i.id from BookItem i where i.book.id = b.id)
              or exists (select a.id from BookBatch a where a.book.id = b.id))
            """)
    long countBooksWithHistory(@Param("id") Long id);

    // 【新增】根据 ISBN 查找图书的方法
    Optional<Book> findByIsbn(String isbn);
    // 【新增】查找库存低于阈值的图书
    List<Book> findByAvailableLessThan(int threshold);

    // 【新增 P1】分页 + 搜索 + 分类分面（q 匹配书名/作者/ISBN，category 精确过滤）
    @Query("SELECT b FROM Book b WHERE " +
            "(:q IS NULL OR :q = '' OR LOWER(b.title) LIKE LOWER(CONCAT('%', :q, '%')) " +
            "OR LOWER(b.author) LIKE LOWER(CONCAT('%', :q, '%')) " +
            "OR LOWER(b.isbn) LIKE LOWER(CONCAT('%', :q, '%'))) " +
            "AND (:category IS NULL OR :category = '' OR b.category = :category)")
    Page<Book> searchBooks(@Param("q") String q, @Param("category") String category, Pageable pageable);
    // (图书分类统计查询保持不变)
    @Query("SELECT NEW com.npu.lms.dto.CategoryStatsDTO(b.category, COUNT(b.id)) " +
            "FROM Book b WHERE b.category IS NOT NULL " +
            "GROUP BY b.category ORDER BY COUNT(b.id) DESC")
    List<CategoryStatsDTO> getBookCategoryStats();

    // --- 【新增：滞销图书统计】 ---
    // (查询所有图书，按最后借阅时间排序)
    // (LEFT JOIN 确保从未被借阅过的书也会被包含，其 MAX(r.borrowTime) 为 NULL)
    @Query("SELECT NEW com.npu.lms.dto.StagnantBookDTO(b.title, b.category, MAX(r.borrowTime)) " +
            "FROM Book b LEFT JOIN BorrowRecord r ON b.id = r.book.id AND r.status IN ('borrowed', 'returned') " +
            "GROUP BY b.id, b.title, b.category " +
            "HAVING MAX(r.borrowTime) < :sixMonthsAgo OR MAX(r.borrowTime) IS NULL " +
            "ORDER BY MAX(r.borrowTime) ASC NULLS FIRST") // NULLS FIRST 确保从未借过的书排在最前面
    List<StagnantBookDTO> findStagnantBooks(@Param("sixMonthsAgo") LocalDateTime sixMonthsAgo, Pageable pageable);
}
