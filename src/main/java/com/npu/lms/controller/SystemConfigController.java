package com.npu.lms.controller;

import com.npu.lms.entity.SystemConfig;
import com.npu.lms.service.SystemConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/config")
@PreAuthorize("hasRole('SUPERADMIN')")
public class SystemConfigController {
    @Autowired
    private SystemConfigService configService;

    @GetMapping
    public ResponseEntity<List<SystemConfig>> getAllConfigs() {
        return ResponseEntity.ok(configService.getAllConfigs());
    }

    @PutMapping("/{key}")
    public ResponseEntity<SystemConfig> updateConfig(@PathVariable String key,
                                                     @RequestBody Map<String, String> payload) {
        String value = payload.get("value");
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("请输入借阅规则的值");
        }
        return ResponseEntity.ok(configService.updateConfig(key, value));
    }

    @ExceptionHandler(SystemConfigService.RuleNotFoundException.class)
    public ResponseEntity<Map<String, Object>> missingRule(SystemConfigService.RuleNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("status", 404, "message", ex.getMessage()));
    }
}
