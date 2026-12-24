package com.npu.lms.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.npu.lms.dto.RecordDTO;
import com.npu.lms.entity.User;
import com.npu.lms.service.ExcelExportService;
import com.npu.lms.service.RecordService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Standalone MVC checks for route binding and JSON shape. Security filter policy is tested separately. */
class RecordControllerContractTest {
    private final User actor = new User();
    private final RecordService service = mock(RecordService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        actor.setId(3L);
        actor.setRole("USER");
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(actor, null, List.of()));

        ObjectMapper mapper = Jackson2ObjectMapperBuilder.json()
                .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        mvc = MockMvcBuilders.standaloneSetup(new RecordController(service, new ExcelExportService()))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    private RecordDTO receipt(String status) {
        var dto = new RecordDTO();
        dto.setId(7L);
        dto.setBookId(2L);
        dto.setBookTitle("书名");
        dto.setUserId(3L);
        dto.setUserName("读者");
        dto.setBorrowDate(LocalDate.of(2026, 8, 1));
        dto.setBorrowTime(dto.getBorrowDate().atTime(8, 31, 12));
        dto.setStatus(status);
        return dto;
    }

    private void check(MockHttpServletRequestBuilder request, String statusName) throws Exception {
        mvc.perform(request.contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {"id":7,"bookId":2,"bookTitle":"书名","userId":3,"userName":"读者",
                         "borrowDate":"2026-08-01","borrowTime":"2026-08-01T08:31:12","dueDate":null,
                         "renewalCount":0,"reservationExpiryDate":null,"returnDate":null,"status":"%s"}
                        """.formatted(statusName), true));
    }

    @Test
    void allSelfServiceRoutesBindThePrincipalAndReturnOnlyRecordFields() throws Exception {
        when(service.borrowBook(2L, actor)).thenReturn(receipt("borrowed"));
        when(service.reserveBook(2L, actor)).thenReturn(receipt("reserved"));
        when(service.renewBook(7L, actor)).thenReturn(receipt("borrowed"));
        when(service.pickupBook(7L, actor)).thenReturn(receipt("borrowed"));
        check(post("/api/records/borrow").content("{\"bookId\":2,\"userId\":99}"), "borrowed");
        check(post("/api/records/reserve").content("{\"bookId\":2}"), "reserved");
        check(put("/api/records/renew/7"), "borrowed");
        check(post("/api/records/7/pickup"), "borrowed");
    }

    @Test
    void staffRoutesBindBothReturnFormatsAndTheExactReservation() throws Exception {
        actor.setRole("ROLE_ADMIN");
        when(service.returnBook(7L, actor)).thenReturn(receipt("returned"));
        when(service.returnBook("isbn", "3", actor)).thenReturn(receipt("returned"));
        when(service.processReservation(7L, actor)).thenReturn(receipt("awaiting_pickup"));
        check(post("/api/records/7/return"), "returned");
        check(post("/api/records/return").content("{\"bookIdentifier\":\"isbn\",\"userId\":\"3\"}"), "returned");
        check(post("/api/records/process-reservation/7"), "awaiting_pickup");
    }
}
