package com.npu.lms.service;

import com.npu.lms.entity.Book;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.Locale;

final class InventoryRules {
    // 限制一次同步请求需要创建的单册和明细数，避免超大参数造成无界循环。
    static final int MAX_COPIES = 10_000;
    static final int MAX_LINES = 1_000;
    static final Comparator<String> ISBN_ORDER = Comparator.comparing(InventoryRules::isbnKey)
            .thenComparing(Comparator.naturalOrder());

    private InventoryRules() { }

    /** 只允许带受控字段提示的校验错误进入表格预检结果。 */
    static final class InvalidField extends IllegalArgumentException {
        InvalidField(String message) {
            super(message);
        }
    }

    static String isbnKey(String isbn) {
        return isbn.strip().toUpperCase(Locale.ROOT);
    }

    static String required(String text, String field) {
        if (text == null || text.isBlank()) {
            throw new InvalidField(field + "不能为空");
        }
        return text.strip();
    }

    static void validateDetails(Book book) {
        book.setTitle(required(book.getTitle(), "书名"));
        book.setAuthor(required(book.getAuthor(), "作者"));
        book.setIsbn(required(book.getIsbn(), "ISBN"));
        validatePrice(book.getPrice());
    }

    static void validateNew(Book book) {
        if (book == null || book.getId() != null) {
            throw new InvalidField("新书不能指定记录号");
        }
        validateDetails(book);
        if (book.getStock() < 0 || book.getStock() > MAX_COPIES || book.getStock() != book.getAvailable()) {
            throw new InvalidField("库存应为 0 至 " + MAX_COPIES + " 的整数，且与初始可借量相同");
        }
    }

    static void validatePrice(BigDecimal price) {
        if (price != null && (price.signum() < 0 || price.scale() > 2
                || price.precision() - (long) price.scale() > 8)) {
            throw new InvalidField("单价应为非负数，最多八位整数和两位小数");
        }
    }
}
