package com.npu.lms.integration;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;

import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "app.mail.enabled=false"})
@EnabledIfEnvironmentVariable(named = "LMS_MYSQL_IT", matches = "true")
@EnabledIfEnvironmentVariable(named = "SPRING_DATASOURCE_URL",
        matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/lms_it_[a-z0-9_]+(\\?.*)?")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProcurementReceiptIT extends LocalHttpFixture {
    Session admin;
    long supplier;
    @BeforeAll
    void init() throws Exception {
        admin = enroll("ROLE_ADMIN");
        supplier = json(call(admin, "POST", "/api/suppliers", Map.of("name", UUID.randomUUID().toString())),
                200).path("id").asLong();
    }

    long order(String... isbns) throws Exception {
        var lines = Arrays.stream(isbns).map(isbn -> Map.of("isbn", isbn, "quantity", 2,
                "title", "Fixture " + isbn, "unitPrice", 3.25)).toList();
        var result = json(call(admin, "POST", "/api/orders", Map.of("supplierId", supplier, "items", lines)), 200);
        assertThat(result.path("totalAmount").asDouble()).isEqualTo(6.5 * isbns.length);
        assertThat(result.path("items").size()).isEqualTo(isbns.length);
        assertThat(result.path("items").get(0).has("purchaseOrder")).isFalse();
        return result.path("id").asLong();
    }

    int count(String sql, Object... params) {
        return jdbc.queryForObject(sql, Integer.class, params);
    }

    JsonNode create(String isbn, int stock) throws Exception {
        return json(call(admin, "POST", "/api/books", Map.of("title", "Fixture", "author", "Test",
                "isbn", isbn, "stock", stock, "available", stock)), 200);
    }

    @Test
    void catalogEntryCreatesPhysicalInventoryAndCannotOverwriteItOnEdit() throws Exception {
        String isbn = UUID.randomUUID().toString();
        long id = create(isbn, 3).path("id").asLong();
        assertThat(count("SELECT COUNT(*) FROM book_batches WHERE book_id=? AND quantity=3", id)).isOne();
        assertThat(count("SELECT COUNT(DISTINCT barcode) FROM book_items WHERE book_id=?", id)).isEqualTo(3);
        var edit = Map.of("id", id, "isbn", isbn, "title", "Updated", "author", "Test", "stock", 99, "available", 0);
        assertThat(call(admin, "POST", "/api/books", edit).statusCode()).isEqualTo(400);
        var updated = json(call(admin, "PUT", "/api/books/" + id, edit), 200);
        assertThat(updated.path("stock").asInt()).isEqualTo(3);
        assertThat(updated.path("available").asInt()).isEqualTo(3);
    }

    @Test
    void twoReceiptsAddStockOnceAndServeWaitingReaderFirst() throws Exception {
        String isbn = UUID.randomUUID().toString();
        long id = create(isbn, 0).path("id").asLong();
        var former = enroll("USER");
        long skipped = json(call(former, "POST", "/api/records/reserve", Map.of("bookId", id)), 200)
                .path("id").asLong();
        jdbc.update("UPDATE users SET role='DISABLED', is_verified=0 WHERE id=?", former.id);
        var reader = enroll("USER");
        long pending = json(call(reader, "POST", "/api/records/reserve", Map.of("bookId", id)), 200)
                .path("id").asLong();
        long orderId = order(isbn);
        String path = "/api/orders/" + orderId + "/receive";
        assertThat(call(reader, "POST", path, null).statusCode()).isEqualTo(403);
        var results = race(() -> call(admin, "POST", path, null), () -> call(admin, "POST", path, null));
        assertThat(results.stream().map(HttpResponse::statusCode)).containsExactlyInAnyOrder(200, 409);
        assertThat(count("SELECT stock FROM books WHERE id=?", id)).isEqualTo(2);
        assertThat(count("SELECT available FROM books WHERE id=?", id)).isOne();
        assertThat(count("SELECT COUNT(*) FROM borrow_records WHERE id=? AND status='awaiting_pickup'", skipped)).isZero();
        assertThat(count("SELECT COUNT(*) FROM borrow_records WHERE id=? AND status='awaiting_pickup'", pending)).isOne();
        assertThat(count("SELECT COUNT(*) FROM book_items WHERE book_id=?", id)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM book_batches b JOIN purchase_order_items i " +
                "ON i.id=b.purchase_order_item_id WHERE b.book_id=? AND i.order_id=?", id, orderId)).isOne();
    }

    @Test
    void receiveAndCancelChooseOneFinalState() throws Exception {
        String isbn = UUID.randomUUID().toString();
        long id = order(isbn);
        String path = "/api/orders/" + id;
        var pair = race(() -> call(admin, "POST", path + "/cancel", null),
                () -> call(admin, "POST", path + "/receive", null));
        assertThat(pair.stream().map(HttpResponse::statusCode)).containsExactlyInAnyOrder(200, 409);
        boolean received = pair.get(1).statusCode() == 200;
        assertThat(jdbc.queryForObject("SELECT status FROM purchase_orders WHERE id=?", String.class, id))
                .isEqualTo(received ? "received" : "cancelled");
        assertThat(count("SELECT COUNT(*) FROM books WHERE isbn=?", isbn)).isEqualTo(received ? 1 : 0);
    }

    @Test
    void secondLineFailureUndoesFirstLineAndLeavesOrderRetryable() throws Exception {
        String first = "A" + UUID.randomUUID();
        String last = "Z" + UUID.randomUUID();
        long id = create(last, 1).path("id").asLong();
        String original = jdbc.queryForObject("SELECT barcode FROM book_items WHERE book_id=?", String.class, id);
        jdbc.update("UPDATE book_items SET barcode=? WHERE book_id=?", UUID.randomUUID().toString(), id);
        long orderId = order(first, last);
        String path = "/api/orders/" + orderId + "/receive";
        assertThat(call(admin, "POST", path, null).statusCode()).isEqualTo(409);
        assertThat(count("SELECT COUNT(*) FROM books WHERE isbn=?", first)).isZero();
        assertThat(count("SELECT stock FROM books WHERE id=?", id)).isOne();
        assertThat(count("SELECT COUNT(*) FROM purchase_orders WHERE id=? AND status='draft'", orderId)).isOne();
        jdbc.update("UPDATE book_items SET barcode=? WHERE book_id=?", original, id);
        assertThat(call(admin, "POST", path, null).statusCode()).isEqualTo(200);
        assertThat(count("SELECT stock FROM books WHERE id=?", id)).isEqualTo(3);
    }
}
