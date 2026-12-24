package com.npu.lms.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.npu.lms.entity.Book;

import java.math.BigDecimal;
import java.time.LocalDate;

/** The create and update endpoints share catalog metadata, but only intake may set inventory. */
public record BookWriteRequest(
        @JsonDeserialize(using = NonNegativeLongDeserializer.class) Long id,
        @JsonDeserialize(using = NonNegativeLongDeserializer.class) Long version,
        String title, String author, String isbn,
        @JsonDeserialize(using = StrictIntegerDeserializer.class) Integer stock,
        @JsonDeserialize(using = StrictIntegerDeserializer.class) Integer available,
        String cover, String category, String publisher, LocalDate publicationDate,
        String status, BigDecimal price, String supplier, String introduction) {

    public Book toNewBook() {
        if (id != null || version != null) {
            throw new IllegalArgumentException("新书不能指定主键或版本");
        }
        if (stock == null || (available != null && !stock.equals(available))) {
            throw new IllegalArgumentException("请填写库存，新书可借数量必须与库存一致");
        }
        Book book = toMetadata();
        book.setStock(stock);
        book.setAvailable(stock);
        return book;
    }

    public Book toMetadata() {
        Book book = new Book();
        book.setId(id);
        book.setTitle(title);
        book.setAuthor(author);
        book.setIsbn(isbn);
        book.setCover(cover);
        book.setCategory(category);
        book.setPublisher(publisher);
        book.setPublicationDate(publicationDate);
        book.setStatus(status);
        book.setPrice(price);
        book.setSupplier(supplier);
        book.setIntroduction(introduction);
        return book;
    }
}
