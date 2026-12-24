package com.npu.lms.controller;

import com.npu.lms.entity.User;
import com.npu.lms.service.RecordService;
import com.npu.lms.dto.RecordDTO;
import com.npu.lms.dto.RecordExportRequest;
import com.npu.lms.dto.PopularBookDTO;
import com.npu.lms.dto.ActiveUserDTO;
import com.npu.lms.dto.PeakTimeDTO;
import com.npu.lms.dto.OverdueUserDTO;

import com.npu.lms.service.ExcelExportService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/records")
public class RecordController {
    private final RecordService recordService;
    private final ExcelExportService excelExportService;

    public RecordController(RecordService recordService, ExcelExportService excelExportService) {
        this.recordService = recordService;
        this.excelExportService = excelExportService;
    }

    @GetMapping
    public ResponseEntity<List<RecordDTO>> getMyRecords(@AuthenticationPrincipal User user) {
        return ResponseEntity.ok(recordService.getRecordsForUser(user));
    }

    @PostMapping("/borrow")
    public ResponseEntity<RecordDTO> borrowBook(@RequestBody Map<String, Long> payload, @AuthenticationPrincipal User user) {
        return ResponseEntity.ok(recordService.borrowBook(payload.get("bookId"), user));
    }

    @PostMapping("/reserve")
    public ResponseEntity<RecordDTO> reserveBook(@RequestBody Map<String, Long> payload, @AuthenticationPrincipal User user) {
        return ResponseEntity.ok(recordService.reserveBook(payload.get("bookId"), user));
    }

    @PostMapping("/{recordId}/pickup")
    public ResponseEntity<RecordDTO> pickupBook(@PathVariable Long recordId, @AuthenticationPrincipal User user) {
        return ResponseEntity.ok(recordService.pickupBook(recordId, user));
    }

    @PutMapping("/renew/{recordId}")
    public ResponseEntity<RecordDTO> renewBook(@PathVariable Long recordId, @AuthenticationPrincipal User user) {
        return ResponseEntity.ok(recordService.renewBook(recordId, user));
    }

    @PostMapping("/{recordId}/return")
    public ResponseEntity<RecordDTO> returnBook(@PathVariable Long recordId, @AuthenticationPrincipal User user) {
        return ResponseEntity.ok(recordService.returnBook(recordId, user));
    }

    @PostMapping("/return")
    public ResponseEntity<RecordDTO> returnBook(@RequestBody Map<String, String> payload, @AuthenticationPrincipal User user) {
        return ResponseEntity.ok(recordService.returnBook(payload.get("bookIdentifier"), payload.get("userId"), user));
    }

    @PostMapping("/process-reservation/{reservationId}")
    public ResponseEntity<RecordDTO> processReservation(@PathVariable Long reservationId, @AuthenticationPrincipal User user) {
        return ResponseEntity.ok(recordService.processReservation(reservationId, user));
    }

    @GetMapping("/export/excel")
    public ResponseEntity<InputStreamResource> exportRecordsExcel(@AuthenticationPrincipal User user,
                                                                  HttpServletResponse response) throws IOException {
        return excel(recordService.getRecordsForUser(user));
    }

    @PostMapping("/export/excel")
    public ResponseEntity<InputStreamResource> exportSelectedRecordsExcel(
            @AuthenticationPrincipal User user, @RequestBody RecordExportRequest request) throws IOException {
        return excel(recordService.recordsForExport(user, request.recordIds(), !Boolean.FALSE.equals(request.mineOnly())));
    }

    private ResponseEntity<InputStreamResource> excel(List<RecordDTO> records) throws IOException {
        String filename = "borrow_records_" + LocalDate.now() + ".xlsx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(new InputStreamResource(excelExportService.exportRecordsToExcel(records)));
    }

    // --- 【数据分析接口 (4 个)】 ---

    // 热门图书 Top 5
    @GetMapping("/analysis/popular-books")
    public ResponseEntity<List<PopularBookDTO>> getPopularBooks() {
        return ResponseEntity.ok(recordService.getTopPopularBooks());
    }

    // 活跃读者 Top 5
    @GetMapping("/analysis/active-users")
    public ResponseEntity<List<ActiveUserDTO>> getActiveUsers() {
        return ResponseEntity.ok(recordService.getTopActiveUsers());
    }

    // 高峰时段
    @GetMapping("/analysis/peak-times")
    public ResponseEntity<List<PeakTimeDTO>> getPeakTimes() {
        return ResponseEntity.ok(recordService.getPeakBorrowingTimes());
    }

    // 【新增】逾期读者
    @GetMapping("/analysis/overdue-users")
    public ResponseEntity<List<OverdueUserDTO>> getOverdueUsers() {
        return ResponseEntity.ok(recordService.getOverdueUsers());
    }
}
