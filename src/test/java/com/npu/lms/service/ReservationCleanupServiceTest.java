package com.npu.lms.service;

import com.npu.lms.repository.BorrowRecordRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.LongStream;

import static org.mockito.Mockito.*;

class ReservationCleanupServiceTest {
    @Test
    void oneConflictDoesNotSkipTheRestOfItsPageOrTheNextPage() {
        Clock clock = Clock.fixed(Instant.parse("2026-08-01T16:00:01Z"), ZoneId.of("Asia/Shanghai"));
        LocalDate today = LocalDate.of(2026, 8, 2);
        var records = mock(BorrowRecordRepository.class);
        var service = mock(RecordService.class);
        var cleanup = new ReservationCleanupService(records, service, clock);
        PageRequest page = PageRequest.of(0, 100);
        List<Long> firstPage = LongStream.rangeClosed(1, 100).boxed().toList();
        when(records.cleanupPage(today, null, 0L, page)).thenReturn(firstPage);
        when(records.cleanupPage(today, null, 100L, page)).thenReturn(List.of(101L));
        when(service.expireOne(1L, today)).thenThrow(new OptimisticLockingFailureException("conflict"));
        when(service.expireOne(101L, today)).thenReturn(true);

        cleanup.cleanupExpiredReservations();

        verify(service, times(101)).expireOne(anyLong(), eq(today));
        verify(service).expireOne(1L, today);
        verify(service).expireOne(2L, today);
        verify(service).expireOne(101L, today);
    }
}
