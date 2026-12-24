package com.npu.lms.security;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** 存量账号兼容带或不带 ROLE_ 的写法。只接受完整 ASCII 角色名。 */
public enum AccountRole {
    USER, ADMIN, SUPERADMIN;

    private static final Pattern VALID = Pattern.compile("(?:ROLE_)?(USER|ADMIN|SUPERADMIN)",
            Pattern.CASE_INSENSITIVE);

    public static Optional<AccountRole> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        var match = VALID.matcher(value);
        return match.matches()
                ? Optional.of(valueOf(match.group(1).toUpperCase(Locale.ROOT)))
                : Optional.empty();
    }

    public String authority() {
        return "ROLE_" + name();
    }
}
