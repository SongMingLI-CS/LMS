package com.npu.lms.service;

import com.npu.lms.controller.RecordController;
import com.npu.lms.entity.Book;
import com.npu.lms.entity.BorrowRecord;
import com.npu.lms.entity.User;
import com.npu.lms.repository.BorrowRecordRepository;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RecordScopeTest {
    @Mock BorrowRecordRepository records;
    @InjectMocks RecordService service;

    private static User actor(String role) {
        User user = new User();
        user.setId(7L);
        user.setRole(role);
        user.setVerified(true);
        user.setName("本人");
        return user;
    }

    private static BorrowRecord loan(long id, String title, User user) {
        Book book = new Book();
        book.setId(id);
        book.setTitle(title);
        BorrowRecord record = new BorrowRecord();
        record.setId(id);
        record.setBook(book);
        record.setUser(user);
        record.setStatus("borrowed");
        return record;
    }

    @ParameterizedTest
    @ValueSource(strings = {"USER", "ROLE_USER"})
    void listAndActualWorkbookShareReaderScope(String role) throws IOException {
        User reader = actor(role);
        User other = actor("ROLE_USER");
        other.setId(99L);
        other.setName("另一位读者");
        BorrowRecord own = loan(21L, "自己的书", reader);
        lenient().when(records.findByUserId(7L)).thenReturn(List.of(own));
        lenient().when(records.findAll()).thenReturn(List.of(own, loan(22L, "别人的书", other)));

        RecordController controller = new RecordController(service, new ExcelExportService());
        assertThat(controller.getMyRecords(reader).getBody()).extracting("userId").containsExactly(7L);
        var response = controller.exportRecordsExcel(reader, null);
        try (var input = response.getBody().getInputStream(); var workbook = new XSSFWorkbook(input)) {
            var sheet = workbook.getSheetAt(0);
            assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(2);
            assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).isEqualTo("自己的书");
            assertThat(sheet.getRow(1).getCell(2).getStringCellValue()).isEqualTo("本人");
        }
        verify(records, times(2)).findByUserId(7L);
        verify(records, never()).findAll();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "ROLE_ADMIN", "SUPERADMIN", "ROLE_SUPERADMIN", "admin"})
    void onlyKnownStaffCanReadAll(String role) {
        service.getRecordsForUser(actor(role));
        verify(records).findAll();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"UNKNOWN", "ROLE_ROLE_ADMIN", "ADMIN_USER", " ADMIN ", "ADMINISTRATOR"})
    void unknownRoleIsDeniedBeforeAnyQuery(String role) {
        assertThatThrownBy(() -> service.getRecordsForUser(actor(role))).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(records);
    }

    @Test
    void rejectsMissingIdentityBeforeAnyQuery() {
        assertThatThrownBy(() -> service.getRecordsForUser(null))
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
        User unidentified = actor("ADMIN");
        unidentified.setId(null);
        assertThatThrownBy(() -> service.getRecordsForUser(unidentified))
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
        verifyNoInteractions(records);
    }
}
