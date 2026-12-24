package com.npu.lms.exception;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ConcurrencyResponseTest {
    @RestController
    static class Fixture {
        @GetMapping("/fixture/{id}")
        void call(@PathVariable Long id) {
            if (id == 1) throw new OptimisticLockingFailureException("sensitive-db-info");
            throw new CannotAcquireLockException("sensitive-db-info");
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Fixture())
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void staleWriteAndLockFailureHaveARetryableResponse() throws Exception {
        for (int id : new int[]{1, 2}) {
            mvc.perform(get("/fixture/{id}", id))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.message").value("数据已变化或正在处理中，请刷新后重试"));
        }
    }

    @Test
    void malformedIdentifierIsNotAServerFailure() throws Exception {
        mvc.perform(get("/fixture/invalid")).andExpect(status().isBadRequest());
    }
}
