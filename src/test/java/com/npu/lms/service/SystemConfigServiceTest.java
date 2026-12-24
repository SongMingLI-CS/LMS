package com.npu.lms.service;

import com.npu.lms.entity.SystemConfig;
import com.npu.lms.exception.CirculationConflictException;
import com.npu.lms.repository.SystemConfigRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SystemConfigServiceTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final SystemConfigRepository repository = mock(SystemConfigRepository.class);
    private final SystemConfigService service = new SystemConfigService(repository, CLOCK);

    private SystemConfig existing(String key, String value) {
        SystemConfig config = new SystemConfig();
        config.setConfigKey(key);
        config.setConfigValue(value);
        when(repository.findByConfigKey(key)).thenReturn(Optional.of(config));
        return config;
    }

    @Test
    void missingRulesRetainAllOriginalDefaults() {
        assertThat(service.getLoanPeriodDays()).isEqualTo(30);
        assertThat(service.getMaxBorrowLimit()).isEqualTo(5);
        assertThat(service.getMaxRenewalLimit()).isEqualTo(1);
        assertThat(service.getReservationExpiryDays()).isEqualTo(3);
    }

    @Test
    void validExistingNumbersAreNotSubjectToAnArbitraryBusinessLimit() {
        existing("LOAN_PERIOD_DAYS", "14");
        existing("MAX_RENEWAL_LIMIT", "0");
        existing("MAX_BORROW_LIMIT", Integer.toString(Integer.MAX_VALUE));
        existing("RESERVATION_EXPIRY_DAYS", "0007");
        assertThat(service.getLoanPeriodDays()).isEqualTo(14);
        assertThat(service.getMaxRenewalLimit()).isZero();
        assertThat(service.getMaxBorrowLimit()).isEqualTo(Integer.MAX_VALUE);
        assertThat(service.getReservationExpiryDays()).isEqualTo(7);
    }

    @Test
    void knownButMissingRuleCannotBeInsertedByUpdate() {
        assertThatThrownBy(() -> service.updateConfig("LOAN_PERIOD_DAYS", "14"))
                .isInstanceOf(SystemConfigService.RuleNotFoundException.class);
        verify(repository, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "0", "-1", "2.5", "1e3", "2147483648"})
    void invalidValuesDoNotAlterTheManagedRow(String value) {
        SystemConfig row = existing("MAX_BORROW_LIMIT", "5");
        assertThatThrownBy(() -> service.updateConfig("MAX_BORROW_LIMIT", value))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(row.getConfigValue()).isEqualTo("5");
        verify(repository, never()).save(any());
    }

    @Test
    void corruptStoredRulesBlockOnlyOperationsThatNeedThem() {
        existing("MAX_BORROW_LIMIT", "-1");
        existing("MAX_RENEWAL_LIMIT", "not-an-int");
        existing("RESERVATION_EXPIRY_DAYS", "0");
        assertThatThrownBy(service::getMaxBorrowLimit).isInstanceOf(CirculationConflictException.class);
        assertThatThrownBy(service::getMaxRenewalLimit).isInstanceOf(CirculationConflictException.class);
        assertThatThrownBy(service::getReservationExpiryDays).isInstanceOf(CirculationConflictException.class);
        assertThat(service.getLoanPeriodDays()).isEqualTo(30);
    }

    @Test
    void storedDeadlineIsRevalidatedAsTimePasses() {
        long days = ChronoUnit.DAYS.between(LocalDate.now(CLOCK), LocalDate.of(9999, 12, 31));
        existing("LOAN_PERIOD_DAYS", Long.toString(days));
        assertThat(service.getLoanPeriodDays()).isEqualTo((int) days);
        var tomorrow = new SystemConfigService(repository, Clock.offset(CLOCK, java.time.Duration.ofDays(1)));
        assertThatThrownBy(tomorrow::getLoanPeriodDays).isInstanceOf(CirculationConflictException.class);
    }
}
