package com.npu.lms.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.npu.lms.service.SystemConfigService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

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
    Session staff;
    @BeforeAll
    void start() throws Exception {
        staff = enroll("ROLE_ADMIN");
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
}
