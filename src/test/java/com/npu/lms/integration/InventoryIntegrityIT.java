package com.npu.lms.integration;

import com.npu.lms.entity.Book;
import com.npu.lms.repository.BookRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Run explicitly on a disposable MySQL instance. Never creates or drops a schema. */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "LMS_MYSQL_IT", matches = "true")
@EnabledIfEnvironmentVariable(named = "SPRING_DATASOURCE_URL",
        matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/lms_it_[a-z0-9_]+(\\?.*)?")
class InventoryIntegrityIT {
    @Autowired BookRepository books;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transaction;

    @Test
    void oldCopyCannotUndoACommittedLoan() {
        Book first = new Book();
        first.setIsbn(UUID.randomUUID().toString());
        first.setTitle("inventory-fixture");
        first.setAuthor("fixture");
        first.setStock(1);
        first.setAvailable(1);
        Long id = books.saveAndFlush(first).getId();
        try {
            Book stale = books.findById(id).orElseThrow();
            transaction.executeWithoutResult(tx -> books.findById(id).orElseThrow().setAvailable(0));
            stale.setTitle("concurrent edit");
            assertThatThrownBy(() -> books.saveAndFlush(stale))
                    .isInstanceOf(OptimisticLockingFailureException.class);
            assertThat(books.findById(id).orElseThrow().getAvailable()).isZero();
        } finally {
            books.deleteById(id);
        }
    }

    @Test
    void databaseRejectsInvalidInventoryRegardlessOfWriter() {
        for (int[] row : new int[][]{{1, -1}, {1, 2}, {-1, 0}}) {
            String isbn = UUID.randomUUID().toString();
            try {
                assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO books (isbn,title,author,stock,available) VALUES (?, 'fixture', 'fixture', ?, ?)",
                        isbn, row[0], row[1])).hasStackTraceContaining("chk_books_inventory");
            } finally {
                jdbc.update("DELETE FROM books WHERE isbn = ?", isbn);
            }
        }
    }
}
