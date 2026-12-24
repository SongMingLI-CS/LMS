package com.npu.lms.controller;

import com.npu.lms.exception.GlobalExceptionHandler;
import com.npu.lms.service.SystemConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SystemConfigContractTest {
    private static final String PATH = "/api/config/LOAN_PERIOD_DAYS";
    private final SystemConfigService service = mock(SystemConfigService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        var controller = new SystemConfigController();
        ReflectionTestUtils.setField(controller, "configService", service);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void missingOrNullValueProducesAHelpful400() throws Exception {
        for (String input : new String[]{"{}", "{\"value\":null}"}) {
            mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(input))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isNotEmpty());
        }
        verifyNoInteractions(service);
    }

    @Test
    void persistenceConflictsKeepTheir409StatusAndHideInternalDetails() throws Exception {
        when(service.updateConfig("LOAN_PERIOD_DAYS", "14"))
                .thenThrow(new DataIntegrityViolationException("internal marker"))
                .thenThrow(new OptimisticLockingFailureException("internal marker"));
        for (int i = 0; i < 2; i++) {
            mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"14\"}"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.message").isNotEmpty())
                    .andExpect(content().string(not(containsString("internal marker"))));
        }
    }
}
