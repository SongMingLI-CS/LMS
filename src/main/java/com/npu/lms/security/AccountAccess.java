package com.npu.lms.security;

import com.npu.lms.entity.User;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Objects;

/** 写操作在取到行锁后复核当前账号，防止使用鉴权后已被撤销的身份。 */
public final class AccountAccess {
    private AccountAccess() {}

    public static User principal() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof User user)
                || user.getId() == null || !available(user)) {
            throw new AccessDeniedException("请使用有效账号登录");
        }
        return user;
    }

    public static User supervisor() {
        var user = principal();
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (AccountRole.parse(user.getRole()).orElse(null) != AccountRole.SUPERADMIN
                || auth.getAuthorities().stream().noneMatch(
                        granted -> AccountRole.SUPERADMIN.authority().equals(granted.getAuthority()))) {
            throw new AccessDeniedException("仅超级管理员可以管理用户");
        }
        return user;
    }

    public static boolean available(User user) {
        return user.isEnabled() && user.isAccountNonLocked()
                && user.isAccountNonExpired() && user.isCredentialsNonExpired();
    }

    public static User checkCurrent(User prior, User current) {
        if (!available(current) || !Objects.equals(prior.getId(), current.getId())
                || !Objects.equals(prior.getUsername(), current.getUsername())
                || prior.getTokenVersion() != current.getTokenVersion()
                || !AccountRole.parse(prior.getRole()).equals(AccountRole.parse(current.getRole()))) {
            throw new DisabledException("账号状态已变更，请重新登录");
        }
        return current;
    }
}
