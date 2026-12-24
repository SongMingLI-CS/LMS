package com.npu.lms.service;

import com.npu.lms.entity.Book;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.npu.lms.service.InventoryRules.*;

/** 在写入事务前读取整张表；结果只包含可展示的字段错误和行号。 */
final class BookImportParser {
    private static final int MAX_BYTES = 5 * 1024 * 1024;

    record Candidate(int row, Book book) { }
    record Preview(List<Candidate> candidates, List<String> errors, int rows) { }

    private BookImportParser() { }

    static Preview parse(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES) {
            throw new InvalidField("请上传不超过 5 MB 的非空 XLSX 文件");
        }
        try (var input = file.getInputStream(); var workbook = new XSSFWorkbook(input)) {
            if (workbook.getNumberOfSheets() == 0) {
                return invalid("工作簿中没有工作表");
            }
            var sheet = workbook.getSheetAt(0);
            Row header = sheet.getRow(0);
            if (header == null || header.getLastCellNum() < 4
                    || !isHeading(header, 0, "书名", "图书名称", "title")
                    || !isHeading(header, 1, "作者", "author")
                    || !isHeading(header, 2, "ISBN", "书号")
                    || !isHeading(header, 3, "库存", "总库存", "库存数量", "stock")) {
                return invalid("请按模板依次提供书名、作者、ISBN 和库存");
            }
            if (sheet.getLastRowNum() > MAX_LINES) {
                return invalid("每次导入最多 " + MAX_LINES + " 行");
            }
            List<Candidate> candidates = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            Map<String, Integer> seen = new HashMap<>();
            int copies = 0;
            int total = 0;
            for (Row row : sheet) {
                if (row.getRowNum() == 0 || empty(row)) {
                    continue;
                }
                total++;
                int number = row.getRowNum() + 1;
                try {
                    Book book = read(row);
                    Integer first = seen.putIfAbsent(isbnKey(book.getIsbn()), number);
                    if (first != null) {
                        throw new InvalidField("ISBN 与第 " + first + " 行重复");
                    }
                    copies += book.getStock();
                    if (copies > MAX_COPIES) {
                        throw new InvalidField("单次导入不超过 " + MAX_COPIES + " 册");
                    }
                    candidates.add(new Candidate(number, book));
                } catch (InvalidField ex) {
                    errors.add("第 " + number + " 行：" + ex.getMessage());
                }
            }
            return total == 0 ? invalid("工作表中没有待导入的数据") : new Preview(candidates, errors, total);
        } catch (IOException | RuntimeException ex) {
            throw new IllegalArgumentException("文件无法解析，请检查 XLSX 格式及内容");
        }
    }

    private static Preview invalid(String message) {
        return new Preview(List.of(), List.of(message), 0);
    }

    private static boolean isHeading(Row row, int position, String... names) {
        Cell cell = row.getCell(position);
        if (cell != null && cell.getCellType() == CellType.STRING) {
            for (String name : names) {
                if (name.equalsIgnoreCase(cell.getStringCellValue().strip())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean empty(Row row) {
        for (Cell cell : row) {
            if (cell.getCellType() != CellType.BLANK
                    && (cell.getCellType() != CellType.STRING || !cell.getStringCellValue().isBlank())) {
                return false;
            }
        }
        return true;
    }

    private static Book read(Row row) {
        Book book = new Book();
        book.setTitle(text(row.getCell(0), "书名"));
        book.setAuthor(text(row.getCell(1), "作者"));
        book.setIsbn(text(row.getCell(2), "ISBN"));
        BigDecimal stock = decimal(row.getCell(3), "库存");
        if (stock == null || stock.signum() < 0 || stock.compareTo(BigDecimal.valueOf(MAX_COPIES)) > 0) {
            throw new InvalidField("库存必须是 0 至 " + MAX_COPIES + " 的整数");
        }
        try {
            book.setStock(stock.intValueExact());
        } catch (ArithmeticException ex) {
            throw new InvalidField("库存必须为整数");
        }
        book.setAvailable(book.getStock());
        book.setCategory(text(row.getCell(4), "分类"));
        book.setPublisher(text(row.getCell(5), "出版社"));
        book.setPrice(decimal(row.getCell(6), "价格"));
        book.setStatus("可借");
        validateNew(book);
        return book;
    }

    private static String text(Cell cell, String label) {
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            return null;
        }
        if (cell.getCellType() != CellType.STRING) {
            throw new InvalidField(label + "请使用文本单元格");
        }
        return cell.getStringCellValue().strip();
    }

    private static BigDecimal decimal(Cell cell, String label) {
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            return null;
        }
        if (cell.getCellType() == CellType.NUMERIC && !org.apache.poi.ss.usermodel.DateUtil.isCellDateFormatted(cell)) {
            return BigDecimal.valueOf(cell.getNumericCellValue());
        }
        String raw = text(cell, label);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (!raw.matches("[0-9]{1,12}(?:[.][0-9]{1,8})?")) {
            throw new InvalidField(label + "格式无效");
        }
        return new BigDecimal(raw);
    }
}
