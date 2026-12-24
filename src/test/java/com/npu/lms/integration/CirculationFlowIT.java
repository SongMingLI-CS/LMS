package com.npu.lms.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.npu.lms.entity.User;
import com.npu.lms.service.RecordService;
import com.npu.lms.service.ReservationCleanupService;
import com.npu.lms.service.SystemConfigService;
import com.npu.lms.service.UserService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "app.mail.enabled=false"})
@EnabledIfEnvironmentVariable(named = "LMS_MYSQL_IT", matches = "true")
@EnabledIfEnvironmentVariable(named = "SPRING_DATASOURCE_URL",
        matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/lms_it_[a-z0-9_]+(\\?.*)?")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CirculationFlowIT extends LocalHttpFixture {
    static final String RECORDS = "/api/records";
    @Autowired SystemConfigService policy;
    @Autowired RecordService circulation;
    @Autowired ReservationCleanupService cleanup;
    @Autowired UserService accounts;
    @Autowired TransactionTemplate transactions;
    Session staff;
    Session supervisor;
    @BeforeAll
    void start() throws Exception {
        staff = enroll("ROLE_ADMIN");
        supervisor = enroll("ROLE_SUPERADMIN");
    }

    long book(int stock) {
        String isbn = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO books (title,author,isbn,stock,available) VALUES (?,?,?,?,?)",
                "fixture-" + isbn, "fiction", isbn, stock, stock);
        return jdbc.queryForObject("SELECT id FROM books WHERE isbn=?", Long.class, isbn);
    }

    HttpResponse<byte[]> command(Session actor, String path, long bookId) throws Exception {
        return call(actor, "POST", RECORDS + "/" + path, Map.of("bookId", bookId));
    }

    int copies(long book) {
        return jdbc.queryForObject("SELECT available FROM books WHERE id=?", Integer.class, book);
    }

    String state(long record) {
        return jdbc.queryForObject("SELECT status FROM borrow_records WHERE id=?", String.class, record);
    }

    User reader() {
        var reader = new User();
        reader.setUsername("reservation-" + UUID.randomUUID());
        reader.setPassword("!");
        reader.setRole("USER");
        reader.setVerified(true);
        return users.saveAndFlush(reader);
    }

    long reserve(User reader, long book) {
        return circulation.reserveBook(book, reader).getId();
    }

    long staffLoan(long book) throws Exception {
        return json(command(staff, "borrow", book), 200).path("id").asLong();
    }

    void disable(User reader) throws Exception {
        assertThat(call(supervisor, "DELETE", "/api/users/" + reader.getId(), null).statusCode()).isEqualTo(204);
    }

    void checkStock(long book, int available) {
        assertThat(copies(book)).isEqualTo(available);
        assertThat(jdbc.queryForObject("""
                SELECT stock - available - (SELECT COUNT(*) FROM borrow_records
                   WHERE book_id = b.id AND status IN ('borrowed','awaiting_pickup'))
                FROM books b WHERE b.id = ?
                """, Integer.class, book)).isZero();
    }

    @Test
    void disablingReaderTransfersHoldOnceEndsQueueAndPreservesOutstandingLoan() throws Exception {
        var reader = reader();
        var next = reader();
        long held = book(1);
        long borrowed = book(1);
        long waiting = book(0);
        long loan = staffLoan(held);
        long hold = reserve(reader, held);
        long behind = reserve(next, held);
        long queued = reserve(reader, waiting);
        long outstanding = circulation.borrowBook(borrowed, reader).getId();
        assertThat(call(staff, "POST", RECORDS + "/" + loan + "/return", null).statusCode()).isEqualTo(200);
        assertThat(state(hold)).isEqualTo("awaiting_pickup");

        disable(reader);
        assertThat(state(hold)).isEqualTo("expired");
        assertThat(state(queued)).isEqualTo("expired");
        assertThat(state(behind)).isEqualTo("awaiting_pickup");
        assertThat(state(outstanding)).isEqualTo("borrowed");
        disable(reader);
        cleanup.cleanupExpiredReservations();
        checkStock(held, 0);
        checkStock(waiting, 0);
        checkStock(borrowed, 0);
        assertThat(call(staff, "POST", RECORDS + "/" + outstanding + "/return", null).statusCode()).isEqualTo(200);
        checkStock(borrowed, 1);
    }

    @Test
    void concurrentDisablesWithoutSuccessorReturnTheHeldCopyOnlyOnce() throws Exception {
        var reader = reader();
        long id = book(1);
        long loan = staffLoan(id);
        long hold = reserve(reader, id);
        assertThat(call(staff, "POST", RECORDS + "/" + loan + "/return", null).statusCode()).isEqualTo(200);
        var replies = race(() -> call(supervisor, "DELETE", "/api/users/" + reader.getId(), null),
                () -> call(supervisor, "DELETE", "/api/users/" + reader.getId(), null));
        assertThat(replies.stream().map(HttpResponse::statusCode)).containsExactly(204, 204);
        assertThat(state(hold)).isEqualTo("expired");
        checkStock(id, 1);
        cleanup.cleanupExpiredReservations();
        checkStock(id, 1);
    }

    @Test
    void returnSkipsAlreadyDisabledHeadButTemporaryLoginLockKeepsPriority() throws Exception {
        var disabled = reader();
        var locked = reader();
        long id = book(1);
        long loan = staffLoan(id);
        long ahead = reserve(disabled, id);
        long behind = reserve(locked, id);
        jdbc.update("UPDATE users SET role='DISABLED', is_verified=0 WHERE id=?", disabled.getId());
        jdbc.update("UPDATE users SET locked_until=DATE_ADD(NOW(), INTERVAL 1 DAY) WHERE id=?", locked.getId());
        jdbc.update("UPDATE borrow_records SET borrow_time=NULL WHERE id=?", ahead);
        assertThat(call(staff, "POST", RECORDS + "/" + loan + "/return", null).statusCode()).isEqualTo(200);
        assertThat(state(behind)).isEqualTo("awaiting_pickup");
        cleanup.cleanupExpiredReservations();
        assertThat(state(ahead)).isEqualTo("expired");
        assertThat(state(behind)).isEqualTo("awaiting_pickup");
        checkStock(id, 0);
    }

    @Test
    void legacyDisabledQueueCannotBlockDirectLoanOrBeAssignedManually() throws Exception {
        var reader = reader();
        long id = book(0);
        long queued = reserve(reader, id);
        jdbc.update("UPDATE users SET role='DISABLED', is_verified=0 WHERE id=?", reader.getId());
        jdbc.update("UPDATE books SET stock=1, available=1 WHERE id=?", id);
        assertThat(call(staff, "POST", RECORDS + "/process-reservation/" + queued, null).statusCode())
                .isEqualTo(409);
        assertThat(command(staff, "borrow", id).statusCode()).isEqualTo(200);
        checkStock(id, 0);
    }

    @Test
    void retrySweepReclaimsLegacyDisabledHoldEvenWithoutDeadline() throws Exception {
        var reader = reader();
        long id = book(1);
        long loan = staffLoan(id);
        long hold = reserve(reader, id);
        assertThat(call(staff, "POST", RECORDS + "/" + loan + "/return", null).statusCode()).isEqualTo(200);
        jdbc.update("UPDATE users SET role='DISABLED', is_verified=0 WHERE id=?", reader.getId());
        jdbc.update("UPDATE borrow_records SET reservation_expiry_date=NULL WHERE id=?", hold);
        disable(reader());
        assertThat(state(hold)).isEqualTo("awaiting_pickup"); // 单个账号事件不清理无关读者
        cleanup.cleanupExpiredReservations();
        cleanup.cleanupExpiredReservations();
        assertThat(state(hold)).isEqualTo("expired");
        checkStock(id, 1);
    }

    @Test
    void failedTransferKeepsTheCopyUntilRetryWithoutBlockingOtherReservations() throws Exception {
        var reader = reader();
        long held = book(1);
        long queued = book(0);
        long loan = staffLoan(held);
        long first = reserve(reader, held);
        long behind = reserve(reader(), held);
        long other = reserve(reader, queued);
        assertThat(call(staff, "POST", RECORDS + "/" + loan + "/return", null).statusCode()).isEqualTo(200);
        jdbc.update("UPDATE borrow_records SET borrow_time=NULL WHERE id=?", behind);

        disable(reader);
        assertThat(users.findById(reader.getId()).orElseThrow().isDisabled()).isTrue();
        assertThat(state(first)).isEqualTo("awaiting_pickup");
        assertThat(state(behind)).isEqualTo("reserved");
        assertThat(state(other)).isEqualTo("expired");
        checkStock(held, 0);
        checkStock(queued, 0);

        jdbc.update("UPDATE borrow_records SET borrow_time=NOW() WHERE id=?", behind);
        cleanup.cleanupExpiredReservations();
        assertThat(state(first)).isEqualTo("expired");
        assertThat(state(behind)).isEqualTo("awaiting_pickup");
        checkStock(held, 0);
    }

    @Test
    void handingOffDoesNotTakeANewAccountLockAfterLockingTheLoan() throws Exception {
        var waiting = reader();
        var operator = users.findById(staff.id).orElseThrow();
        long id = book(1);
        long loan = staffLoan(id);
        long behind = reserve(waiting, id);
        transactions.executeWithoutResult(status -> {
            // 外层事务持有候补人行锁；归还使用另一连接，联表 FOR UPDATE 在这里会自锁。
            users.lockAccountById(waiting.getId()).orElseThrow();
            assertThat(circulation.returnBook(loan, operator).getStatus()).isEqualTo("returned");
        });
        assertThat(state(behind)).isEqualTo("awaiting_pickup");
        checkStock(id, 0);
    }

    @Test
    void rolledBackDisableNeverEndsTheReservation() throws Exception {
        var reader = reader();
        long id = book(0);
        long queued = reserve(reader, id);
        var actor = users.findById(supervisor.id).orElseThrow();
        try {
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(actor, null, actor.getAuthorities()));
            transactions.executeWithoutResult(status -> {
                assertThat(accounts.deleteUser(reader.getId())).isTrue();
                users.flush();
                status.setRollbackOnly();
            });
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(users.findById(reader.getId()).orElseThrow().isDisabled()).isFalse();
        assertThat(state(queued)).isEqualTo("reserved");
        checkStock(id, 0);
    }

    @Test
    void disableRacingWithReturnAlwaysLeavesOneEligibleHold() throws Exception {
        var reader = reader();
        long id = book(1);
        long loan = staffLoan(id);
        long ahead = reserve(reader, id);
        long behind = reserve(reader(), id);
        var replies = race(() -> call(supervisor, "DELETE", "/api/users/" + reader.getId(), null),
                () -> call(staff, "POST", RECORDS + "/" + loan + "/return", null));
        assertThat(replies.stream().map(HttpResponse::statusCode)).containsExactly(204, 200);
        assertThat(state(ahead)).isEqualTo("expired");
        assertThat(state(behind)).isEqualTo("awaiting_pickup");
        checkStock(id, 0);
    }

    @Test
    void oneWinnerForLastCopyAndForRepeatedReturn() throws Exception {
        long id = book(1);
        var left = enroll("USER");
        var right = enroll("ROLE_USER");
        var results = race(() -> command(left, "borrow", id), () -> command(right, "borrow", id));
        assertThat(results.stream().map(HttpResponse::statusCode)).containsExactlyInAnyOrder(200, 409);
        JsonNode loan = json(results.stream().filter(r -> r.statusCode() == 200).findFirst().orElseThrow(), 200);
        assertThat(loan.has("user") || loan.has("book")).isFalse();
        assertThat(loan.path("bookId").asLong()).isEqualTo(id);
        assertThat(copies(id)).isZero();
        String path = RECORDS + "/" + loan.path("id").asLong() + "/return";
        assertThat(call(left, "POST", path, null).statusCode()).isEqualTo(403);
        var returned = race(() -> call(staff, "POST", path, null), () -> call(staff, "POST", path, null));
        assertThat(returned.stream().map(HttpResponse::statusCode)).containsExactlyInAnyOrder(200, 409);
        assertThat(copies(id)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM borrow_records WHERE book_id=? AND status='returned'",
                Integer.class, id)).isOne();
    }

    @Test
    void readerQuotaCannotBeOvershotByBorrowingDifferentTitlesInParallel() throws Exception {
        var user = enroll("USER");
        int max = policy.getMaxBorrowLimit();
        assertThat(max).isBetween(1, 25);
        for (int i = 1; i < max; i++) {
            assertThat(command(user, "borrow", book(1)).statusCode()).isEqualTo(200);
        }
        long a = book(1);
        long b = book(1);
        var results = race(() -> command(user, "borrow", a), () -> command(user, "borrow", b));
        assertThat(results.stream().map(HttpResponse::statusCode)).containsExactlyInAnyOrder(200, 409);
        assertThat(copies(a) + copies(b)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM borrow_records WHERE user_id=? AND status='borrowed'",
                Integer.class, user.id)).isEqualTo(max);
    }

    @Test
    void queuesAndExportsKeepTheSameOwnershipAndStock() throws Exception {
        var reader = enroll("USER");
        var first = enroll("ROLE_USER");
        var second = enroll("USER");
        long id = book(1);
        long loan = json(command(reader, "borrow", id), 200).path("id").asLong();
        long ahead = json(command(first, "reserve", id), 200).path("id").asLong();
        long behind = json(command(second, "reserve", id), 200).path("id").asLong();
        jdbc.update("UPDATE borrow_records SET borrow_time='2026-01-01 12:00:00' WHERE id IN (?,?)", ahead, behind);
        assertThat(command(first, "reserve", id).statusCode()).isEqualTo(409);
        assertThat(call(first, "PUT", RECORDS + "/renew/" + loan, null).statusCode()).isEqualTo(403);
        var mine = json(call(reader, "GET", RECORDS, null), 200);
        assertThat(mine.size()).isOne();
        assertThat(mine.get(0).path("userId").asLong()).isEqualTo(reader.id);
        var export = call(reader, "GET", RECORDS + "/export/excel", null);
        assertThat(export.statusCode()).isEqualTo(200);
        try (var xls = new XSSFWorkbook(new ByteArrayInputStream(export.body()))) {
            assertThat(xls.getSheetAt(0).getPhysicalNumberOfRows()).isEqualTo(2);
        }
        assertThat(call(staff, "POST", RECORDS + "/" + loan + "/return", null).statusCode()).isEqualTo(200);
        assertThat(state(ahead)).isEqualTo("awaiting_pickup");
        assertThat(state(behind)).isEqualTo("reserved");
        assertThat(copies(id)).isZero();
        String path = RECORDS + "/" + ahead + "/pickup";
        assertThat(call(second, "POST", path, null).statusCode()).isEqualTo(403);
        var taken = race(() -> call(first, "POST", path, null), () -> call(first, "POST", path, null));
        assertThat(taken.stream().map(HttpResponse::statusCode)).containsExactlyInAnyOrder(200, 409);
        assertThat(state(ahead)).isEqualTo("borrowed");
        assertThat(copies(id)).isZero();
        assertThat(call(staff, "POST", RECORDS + "/" + ahead + "/return", null).statusCode()).isEqualTo(200);
        assertThat(state(behind)).isEqualTo("awaiting_pickup");
        assertThat(copies(id)).isZero();
    }

    @Test
    void allocationFailureRollsBackTheReturnAndCanBeRetried() throws Exception {
        var reader = enroll("USER");
        var next = enroll("USER");
        long id = book(1);
        long loan = json(command(reader, "borrow", id), 200).path("id").asLong();
        long queued = json(command(next, "reserve", id), 200).path("id").asLong();
        jdbc.update("UPDATE borrow_records SET borrow_time=NULL WHERE id=?", queued);
        String path = RECORDS + "/" + loan + "/return";
        assertThat(call(staff, "POST", path, null).statusCode()).isEqualTo(409);
        assertThat(state(loan)).isEqualTo("borrowed");
        assertThat(state(queued)).isEqualTo("reserved");
        assertThat(copies(id)).isZero();
        jdbc.update("UPDATE borrow_records SET borrow_time=CURRENT_TIMESTAMP WHERE id=?", queued);
        assertThat(call(staff, "POST", path, null).statusCode()).isEqualTo(200);
        assertThat(state(queued)).isEqualTo("awaiting_pickup");
    }

    @Test
    void filteredExportUsesAuthorizedIdsInScreenOrderOrFailsAsAWhole() throws Exception {
        String url = RECORDS + "/export/excel";
        var reader = enroll("USER");
        long first = json(command(reader, "reserve", book(0)), 200).path("id").asLong();
        long second = json(command(reader, "reserve", book(0)), 200).path("id").asLong();
        long other = json(command(staff, "reserve", book(0)), 200).path("id").asLong();
        var selected = Map.of("recordIds", java.util.List.of(second, first), "mineOnly", false);
        for (Session actor : java.util.List.of(reader, supervisor)) {
            var response = call(actor, "POST", url, selected);
            assertThat(response.statusCode()).isEqualTo(200);
            try (var xls = new XSSFWorkbook(new ByteArrayInputStream(response.body()))) {
                var sheet = xls.getSheetAt(0);
                assertThat(sheet.getLastRowNum()).isEqualTo(2);
                assertThat(sheet.getRow(1).getCell(0).getNumericCellValue()).isEqualTo(second);
                assertThat(sheet.getRow(2).getCell(0).getNumericCellValue()).isEqualTo(first);
            }
        }
        var mixed = java.util.List.of(first, other);
        assertThat(call(reader, "POST", url, Map.of("recordIds", mixed, "mineOnly", false)).statusCode()).isEqualTo(409);
        assertThat(call(staff, "POST", url, Map.of("recordIds", mixed, "mineOnly", true)).statusCode()).isEqualTo(409);
        var justMine = Map.of("recordIds", java.util.List.of(other), "mineOnly", true);
        assertThat(call(staff, "POST", url, justMine).statusCode()).isEqualTo(200);
    }

    @Test
    void emptyInvalidOrMissingRecordSelectionNeverFallsBackToAll() throws Exception {
        String url = RECORDS + "/export/excel";
        for (var ids : java.util.List.of(java.util.List.of(), java.util.List.of(0), java.util.List.of(1, 1),
                java.util.List.of(1.9), java.util.List.of("x"), java.util.Collections.nCopies(10001, 1))) {
            assertThat(call(staff, "POST", url, Map.of("recordIds", ids, "mineOnly", false)).statusCode()).isEqualTo(400);
        }
        assertThat(call(staff, "POST", url, Map.of()).statusCode()).isEqualTo(400);
        assertThat(call(staff, "POST", url, Map.of("recordIds", java.util.List.of(Long.MAX_VALUE),
                "mineOnly", false)).statusCode()).isEqualTo(409);
    }
}
