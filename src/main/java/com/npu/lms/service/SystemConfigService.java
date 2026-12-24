package com.npu.lms.service;

import com.npu.lms.entity.SystemConfig;
import com.npu.lms.exception.CirculationConflictException;
import com.npu.lms.repository.SystemConfigRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

@Service
public class SystemConfigService {
    private final SystemConfigRepository configRepository;
    private final Clock clock;

    public SystemConfigService(SystemConfigRepository configRepository, Clock clock) {
        this.configRepository = configRepository;
        this.clock = clock;
    }

    private enum Rule {
        MAX_BORROW_LIMIT(5), MAX_RENEWAL_LIMIT(1), RESERVATION_EXPIRY_DAYS(3), LOAN_PERIOD_DAYS(30);

        final int fallback;

        Rule(int fallback) {
            this.fallback = fallback;
        }

        static Rule known(String key) {
            for (Rule candidate : values()) {
                if (candidate.name().equals(key)) {
                    return candidate;
                }
            }
            return null;
        }
    }

    public static final class RuleNotFoundException extends RuntimeException {
        public RuleNotFoundException() {
            super("未找到该借阅规则");
        }
    }

    public int getMaxBorrowLimit() {
        return read(Rule.MAX_BORROW_LIMIT);
    }

    public int getMaxRenewalLimit() {
        return read(Rule.MAX_RENEWAL_LIMIT);
    }

    public int getReservationExpiryDays() {
        return read(Rule.RESERVATION_EXPIRY_DAYS);
    }

    public int getLoanPeriodDays() {
        return read(Rule.LOAN_PERIOD_DAYS);
    }

    /** 让事务决定可见性。只在缺行时沿用原默认值，已损坏的规则不得被静默替换。 */
    private int read(Rule rule) {
        var config = configRepository.findByConfigKey(rule.name());
        if (config.isEmpty()) {
            return rule.fallback;
        }
        try {
            return parse(rule, config.get().getConfigValue());
        } catch (IllegalArgumentException invalid) {
            throw new CirculationConflictException("借阅规则配置无效，请联系超级管理员核对");
        }
    }

    @PreAuthorize("hasRole('SUPERADMIN')")
    public List<SystemConfig> getAllConfigs() {
        return configRepository.findAll().stream()
                .filter(row -> Rule.known(row.getConfigKey()) != null)
                .toList();
    }

    @PreAuthorize("hasRole('SUPERADMIN')")
    @Transactional
    public SystemConfig updateConfig(String key, String value) {
        Rule rule = Rule.known(key);
        if (rule == null) {
            throw new RuleNotFoundException();
        }
        SystemConfig config = configRepository.findByConfigKey(key)
                .filter(row -> key.equals(row.getConfigKey()))
                .orElseThrow(RuleNotFoundException::new);
        int parsed = parse(rule, value);
        config.setConfigValue(Integer.toString(parsed));
        return configRepository.save(config);
    }

    private int parse(Rule rule, String value) {
        final int number;
        try {
            number = Integer.parseInt(value);
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("请输入有效的整数");
        }
        switch (rule) {
            case MAX_RENEWAL_LIMIT -> {
                if (number < 0) {
                    throw new IllegalArgumentException("最大续借次数不能为负数");
                }
            }
            case MAX_BORROW_LIMIT -> {
                if (number <= 0) {
                    throw new IllegalArgumentException("最大借阅数量必须大于零");
                }
            }
            case LOAN_PERIOD_DAYS, RESERVATION_EXPIRY_DAYS -> {
                if (!CirculationRules.validDeadline(LocalDate.now(clock), number)) {
                    throw new IllegalArgumentException("天数必须为正整数，且截止日期不能超过 9999 年 12 月 31 日");
                }
            }
        }
        return number;
    }
}
