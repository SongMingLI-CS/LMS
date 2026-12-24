package com.npu.lms.service;

import com.npu.lms.repository.BookRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BookServiceTest {

    private BookRepository bookRepository;
    private BookService bookService;

    @BeforeEach
    void setUp() {
        bookRepository = mock(BookRepository.class);
        bookService = new BookService(bookRepository, mock(InventoryIntakeService.class));
    }

    @Test
    void searchCapsPageSizeTo100() {
        when(bookRepository.searchBooks(isNull(), isNull(), any(Pageable.class))).thenReturn(Page.empty());

        bookService.searchBooks(null, null, 0, 1000, "id,asc");

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(bookRepository).searchBooks(isNull(), isNull(), captor.capture());
        assertEquals(100, captor.getValue().getPageSize());
    }

    @Test
    void searchClampsNegativePageToZero() {
        when(bookRepository.searchBooks(isNull(), isNull(), any(Pageable.class))).thenReturn(Page.empty());

        bookService.searchBooks(null, null, -5, 20, null);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(bookRepository).searchBooks(isNull(), isNull(), captor.capture());
        assertEquals(0, captor.getValue().getPageNumber());
    }

    @Test
    void blankQueryAndCategoryBecomeNull() {
        when(bookRepository.searchBooks(isNull(), isNull(), any(Pageable.class))).thenReturn(Page.empty());

        bookService.searchBooks("   ", "", 0, 20, null);

        verify(bookRepository).searchBooks(isNull(), isNull(), any(Pageable.class));
    }

    @Test
    void parseSortRejectsUnknownField() {
        Sort sort = bookService.parseSort("hackedField,desc");
        assertEquals("id", sort.iterator().next().getProperty());
    }

    @Test
    void parseSortAcceptsKnownFieldDesc() {
        Sort sort = bookService.parseSort("title,desc");
        assertEquals("title", sort.iterator().next().getProperty());
        assertTrue(sort.getOrderFor("title").isDescending());
    }

    @Test
    void delimiterOnlySortAndRepeatedIdFallBackToASingleOrder() {
        assertEquals(Sort.by("id"), bookService.parseSort(","));
        assertEquals(Sort.by("id"), bookService.parseSort(",,,"));
        assertEquals(Sort.by(Sort.Direction.DESC, "id"), bookService.parseSort(" id , desc "));
    }

    @Test
    void tiesAreResolvedByIdAcrossCatalogPages() {
        assertEquals(Sort.by(Sort.Order.desc("available"), Sort.Order.asc("id")),
                bookService.parseSort("available,desc"));
        assertEquals(Sort.by(Sort.Order.asc("title"), Sort.Order.asc("id")),
                bookService.parseSort("title"));
    }
}
