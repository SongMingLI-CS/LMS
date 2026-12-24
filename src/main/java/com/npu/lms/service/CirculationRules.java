package com.npu.lms.service;

import com.npu.lms.entity.BorrowRecord;
import com.npu.lms.entity.User;
import com.npu.lms.security.AccountRole;
import com.npu.lms.security.AccountAccess;
import com.npu.lms.exception.CirculationConflictException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;

import java.util.List;
import java.util.Optional;

final class CirculationRules {
    static final String BORROWED = "borrowed";
    static final String RETURNED = "returned";
    static final String RESERVED = "reserved";
    static final String AWAITING_PICKUP = "awaiting_pickup";
    static final String EXPIRED = "expired";

    private CirculationRules() { }

    static boolean hasLibraryScope(User user) {
        if (user == null || user.getId() == null || user.getId() <= 0) {
            throw new AuthenticationCredentialsNotFoundException("用户未登录");
        }
        if (!AccountAccess.available(user)) {
            throw new AccessDeniedException("账号无流通权限");
        }
        var role = AccountRole.parse(user.getRole()).orElseThrow(() -> new AccessDeniedException("账号无流通权限"));
        return role == AccountRole.ADMIN || role == AccountRole.SUPERADMIN;
    }

    static void requireStaff(User user) {
        if (!hasLibraryScope(user)) {
            throw new AccessDeniedException("需要管理员权限");
        }
    }

    static long requireId(Long id) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("请提供有效的编号");
        }
        return id;
    }

    static void requireStatus(BorrowRecord record, String status) {
        if (!status.equals(record.getStatus())) {
            throw new CirculationConflictException("记录状态已变化，请刷新后重试");
        }
    }

    static Optional<BorrowRecord> singleActive(List<BorrowRecord> records) {
        if (records.size() > 1) {
            throw new CirculationConflictException("存在重复的流通记录，请联系馆员核对");
        }
        return records.stream().findFirst();
    }

    static int positiveDays(int days) {
        if (days <= 0) {
            throw new CirculationConflictException("期限配置无效，请联系管理员");
        }
        return days;
    }
}
