package com.npu.lms.repository;

// 1. 引入所有必需的 DTO
import com.npu.lms.dto.PopularBookDTO;
import com.npu.lms.dto.ActiveUserDTO;
import com.npu.lms.dto.PeakTimeDTO;
import com.npu.lms.dto.OverdueUserDTO; // 引入逾期 DTO

import com.npu.lms.entity.BorrowRecord;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface BorrowRecordRepository extends JpaRepository<BorrowRecord, Long> {

    // --- (数据分析 JPQL 查询) ---

    // 1. 热门图书 Top 5 (【修复后】)
    @Query("SELECT NEW com.npu.lms.dto.PopularBookDTO(b.title, COUNT(r.book.id)) " +
            "FROM BorrowRecord r JOIN r.book b " +
            // 我们要统计所有借阅记录 (包括 'borrowed' 和 'returned')，所以删除 WHERE r.status
            "WHERE r.status IN ('borrowed', 'returned') " +
            "GROUP BY b.id, b.title ORDER BY COUNT(r.book.id) DESC, b.id ASC")
    List<PopularBookDTO> findTop5PopularBooks(Pageable pageable);

    // 2. 活跃读者 Top 5
    @Query("SELECT NEW com.npu.lms.dto.ActiveUserDTO(u.name, COUNT(r.user.id)) " +
            "FROM BorrowRecord r JOIN r.user u " +
            "WHERE r.status = 'borrowed' " +
            "GROUP BY u.id, u.name ORDER BY COUNT(r.user.id) DESC, u.id ASC")
    List<ActiveUserDTO> findTop5ActiveUsers(Pageable pageable);

    // 3. 借阅高峰时段 (原生 SQL)
    @Query(value = "SELECT " +
            "    CASE " +
            "        WHEN HOUR(r.borrow_time) BETWEEN 9 AND 10 THEN '9-11' " +
            "        WHEN HOUR(r.borrow_time) BETWEEN 11 AND 12 THEN '11-13' " +
            "        WHEN HOUR(r.borrow_time) BETWEEN 13 AND 14 THEN '13-15' " +
            "        WHEN HOUR(r.borrow_time) BETWEEN 15 AND 16 THEN '15-17' " +
            "        WHEN HOUR(r.borrow_time) BETWEEN 17 AND 18 THEN '17-19' " +
            "        ELSE 'Other' " +
            "    END AS hourSlot, " +
            "    COUNT(r.id) AS count " +
            "FROM borrow_records r " +
            "WHERE r.status IN ('borrowed','returned') AND HOUR(r.borrow_time) BETWEEN 9 AND 18 " +
            "GROUP BY hourSlot " +
            "ORDER BY MIN(HOUR(r.borrow_time))",
            nativeQuery = true)
    List<Object[]> getPeakBorrowingTimesNative(); // 返回 Object 数组

    // 4. 【新增】逾期读者统计
    // (查询当前状态为 'borrowed' 且应还日期已过的记录)
    @Query("SELECT NEW com.npu.lms.dto.OverdueUserDTO(u.name, COUNT(r.id)) " +
            "FROM BorrowRecord r JOIN r.user u " +
            "WHERE r.status = 'borrowed' AND r.dueDate < CURRENT_DATE " +
            "GROUP BY u.name ORDER BY COUNT(r.id) DESC")
    List<OverdueUserDTO> findOverdueUsers();


    @Override
    @EntityGraph(attributePaths = {"book", "user"})
    List<BorrowRecord> findAll();

    @EntityGraph(attributePaths = {"book", "user"})
    List<BorrowRecord> findByUserId(Long userId);

    @EntityGraph(attributePaths = {"book", "user"})
    List<BorrowRecord> findByIdIn(List<Long> ids);

    @EntityGraph(attributePaths = {"book", "user"})
    List<BorrowRecord> findByIdInAndUserId(List<Long> ids, Long userId);

    // 只取定位键，避免锁定书目之前把旧状态加载到 JPA 一级缓存。
    interface RecordRef {
        Long getId();
        Long getBookId();
        Long getUserId();
    }

    @Query("select r.id as id, r.book.id as bookId, r.user.id as userId from BorrowRecord r where r.id = :id")
    Optional<RecordRef> locate(@Param("id") Long id);

    @Query("""
            select r.id as id, r.book.id as bookId, r.user.id as userId from BorrowRecord r
            where r.book.id = :bookId and r.status = 'borrowed' and (:userId is null or r.user.id = :userId)
            order by r.id
            """)
    List<RecordRef> returnCandidates(@Param("bookId") Long bookId, @Param("userId") Long userId, Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from BorrowRecord r where r.id = :id")
    Optional<BorrowRecord> lockById(@Param("id") Long id);

    long countByUserIdAndStatus(Long userId, String status);

    @Query("""
            select r from BorrowRecord r where r.book.id = :bookId and r.user.id = :userId
            and r.status in ('borrowed', 'reserved', 'awaiting_pickup') order by r.id
            """)
    List<BorrowRecord> activeForReader(@Param("bookId") Long bookId, @Param("userId") Long userId, Pageable page);

    // 外层锁定排队记录。用子查询读取已提交的角色，避免 FOR UPDATE 联表逆序锁住其他读者。
    String ELIGIBLE_QUEUE = """
            from BorrowRecord r where r.book.id = :bookId and r.status = 'reserved'
              and (select u.role from User u where u.id = r.user.id) <> 'DISABLED'
            """;

    @Query("select count(r) " + ELIGIBLE_QUEUE)
    long eligibleQueueSize(@Param("bookId") Long bookId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r " + ELIGIBLE_QUEUE + " order by r.borrowTime, r.id")
    List<BorrowRecord> lockQueue(@Param("bookId") Long bookId, Pageable page);

    // 提交后监听器不能继续使用刚提交的账号事务。仅取主键，每笔由流通服务加锁复核。
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    @Query("""
            select r.id from BorrowRecord r where r.id > :afterId
              and ((:userId is null and r.status = 'awaiting_pickup' and r.reservationExpiryDate < :today)
                or (r.status in ('reserved', 'awaiting_pickup') and r.user.role = 'DISABLED'
                    and (:userId is null or r.user.id = :userId)))
            order by r.id
            """)
    List<Long> cleanupPage(@Param("today") LocalDate today, @Param("userId") Long userId,
                           @Param("afterId") Long afterId, Pageable page);
}
