package com.npu.lms.service;

import com.npu.lms.entity.Book;
import com.npu.lms.exception.CirculationConflictException;
import com.npu.lms.repository.BookBatchRepository;
import com.npu.lms.repository.BookRepository;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class BookIntakeTest {
    private final BookRepository books = mock(BookRepository.class);
    private final BookBatchRepository batches = mock(BookBatchRepository.class);
    private final BookItemService items = mock(BookItemService.class);
    private final BookService service = new BookService(books,
            new InventoryIntakeService(books, batches, items, mock(ReservationAllocator.class)));

    @BeforeEach
    void setup() {
        when(books.save(any(Book.class))).thenAnswer(invocation -> {
            Book book = invocation.getArgument(0);
            if (book.getId() == null) {
                book.setId(42L); // IDENTITY 回填到原对象。
            }
            return book;
        });
    }

    private Book input(int stock) {
        Book book = new Book();
        book.setTitle("新书");
        book.setAuthor("作者");
        book.setIsbn("001234");
        book.setStock(stock);
        book.setAvailable(stock);
        book.setPrice(new BigDecimal("5.20"));
        return book;
    }

    @Test
    void generatedIdStillCreatesInitialBatchAndItems() {
        Book result = service.saveBook(input(3));
        assertThat(result.getId()).isEqualTo(42L);
        assertThat(result.getAvailable()).isEqualTo(3);
        verify(batches).save(argThat(batch -> batch.getBook() == result && batch.getQuantity() == 3
                && new BigDecimal("5.20").equals(batch.getPrice())));
        verify(items).generateItemsForBook(result);
    }

    @Test
    void zeroStockIsOnlyACatalogEntry() {
        assertThat(service.saveBook(input(0)).getAvailable()).isZero();
        verifyNoInteractions(items, batches);
    }

    @Test
    void rejectsSpoofedBookAndInvalidStockOrAvailability() {
        Book existing = input(3);
        existing.setId(42L);
        Book misleading = input(3);
        misleading.setAvailable(1);
        assertThatThrownBy(() -> service.saveBook(existing)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.saveBook(input(-1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.saveBook(misleading)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.saveBook(input(Integer.MAX_VALUE))).isInstanceOf(IllegalArgumentException.class);
        verify(books, never()).save(any());
    }

    @Test
    void metadataEditsCannotChangeInventory() {
        Book existing = input(4);
        existing.setId(42L);
        existing.setAvailable(2);
        when(books.lockById(42L)).thenReturn(Optional.of(existing));
        Book change = input(40);
        change.setTitle("更新后的书名");
        Book updated = service.updateBook(42L, change, null);
        assertThat(updated.getStock()).isEqualTo(4);
        assertThat(updated.getAvailable()).isEqualTo(2);
        assertThat(updated.getTitle()).isEqualTo("更新后的书名");
        verifyNoInteractions(items, batches);
    }

    @Test
    void cannotDeleteStockedBook() {
        Book existing = input(4);
        existing.setId(42L);
        when(books.lockById(42L)).thenReturn(Optional.of(existing));
        assertThatThrownBy(() -> service.deleteBook(42L)).isInstanceOf(CirculationConflictException.class);
        verify(books, never()).deleteById(anyLong());
    }

    @Test
    void workbookUsesInitialIntakeAndPreservesLeadingZeroes() throws IOException {
        var result = service.importBooksFromExcel(upload(new Object[]{"书", "作者", "001234", 3, "类", "", "5.20"}));
        assertThat(result).containsEntry("success", 1).containsEntry("failed", 0);
        verify(books).save(argThat(book -> "001234".equals(book.getIsbn()) && book.getAvailable() == 3));
        verify(batches).save(argThat(batch -> batch.getQuantity() == 3));
        verify(items).generateItemsForBook(argThat(book -> book.getId() == 42L));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-1", "1.5", "abc", "1E100000", "2147483647"})
    void invalidStockNeverDefaultsOrTruncates(String stock) throws IOException {
        var result = service.importBooksFromExcel(upload(new Object[]{"书", "作者", "001234", stock}));
        assertThat(result).containsEntry("success", 0).containsEntry("failed", 1);
        verify(books, never()).saveAll(any());
        verify(books, never()).save(any());
        verifyNoInteractions(items, batches);
    }

    @Test
    void validationRejectsMissingAuthorNumericIsbnBadPriceFormulaAndDuplicateBeforeWriting() throws IOException {
        var result = service.importBooksFromExcel(upload(
                new Object[]{"书", "作者", "001234", 1},
                new Object[]{"书", "", "002", 1},
                new Object[]{"书", "作者", 123, 1},
                new Object[]{"书", "作者", "004", 1, "", "", "-5"},
                new Object[]{"书", "作者", "005", 1, "", "", "3.1415"},
                new Object[]{"书", "作者", "006", "=1+1"},
                new Object[]{"书", "作者", " 001234 ", 2}));
        assertThat(result).containsEntry("success", 0);
        assertThat(result.get("errors").toString()).contains("3", "4", "5", "6", "7", "8");
        verify(books, never()).saveAll(any());
        verify(books, never()).save(any());
        verifyNoInteractions(items, batches);
    }

    @Test
    void duplicateAlreadyInCatalogRejectsAllRowsWithSafeSummary() throws IOException {
        when(books.existingIsbns(anyCollection())).thenReturn(java.util.List.of("001234"));
        var result = service.importBooksFromExcel(upload(
                new Object[]{"不应出现在错误中的书名", "作者", "001234", 1},
                new Object[]{"另一行", "作者", "001235", 1}));
        assertThat(result).containsEntry("success", 0).containsEntry("failed", 2);
        assertThat(result.get("message").toString()).contains("第 2 行").doesNotContain("001234", "不应出现在错误中的书名");
        verify(books, never()).save(any());
    }

    @Test
    void workbookZeroStockAlsoSkipsBatchAndItems() throws IOException {
        var result = service.importBooksFromExcel(upload(new Object[]{"书", "作者", "0000", 0}));
        assertThat(result).containsEntry("success", 1).containsEntry("failed", 0);
        verify(books).save(argThat(row -> row.getStock() == 0 && row.getAvailable() == 0));
        verifyNoInteractions(batches, items);
    }

    @Test
    void parseFailureDoesNotExposeWorkbookBytesOrParserDetails() {
        var bad = new MockMultipartFile("file", "broken.xlsx", "application/octet-stream",
                "internal-only".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThatThrownBy(() -> service.importBooksFromExcel(bad)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("文件无法解析，请检查 XLSX 格式及内容");
        verifyNoInteractions(books, batches, items);
    }

    private MockMultipartFile upload(Object[]... rows) throws IOException {
        try (var workbook = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet();
            var header = sheet.createRow(0);
            String[] names = {"书名", "作者", "ISBN", "库存", "分类", "出版社", "价格"};
            for (int i = 0; i < names.length; i++) {
                header.createCell(i).setCellValue(names[i]);
            }
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r + 1);
                for (int i = 0; i < rows[r].length; i++) {
                    Object value = rows[r][i];
                    var cell = row.createCell(i);
                    if (value instanceof Number number) {
                        cell.setCellValue(number.doubleValue());
                    } else if (value.toString().startsWith("=")) {
                        cell.setCellFormula(value.toString().substring(1));
                    } else {
                        cell.setCellValue(value.toString());
                    }
                }
            }
            workbook.write(out);
            return new MockMultipartFile("file", "books.xlsx", "application/octet-stream", out.toByteArray());
        }
    }
}
