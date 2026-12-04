package com.resilientops.expenseguard.audit;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.util.Map;

@ConfigurationProperties(prefix = "policy")
public record PolicyProperties(String currency,
                               BigDecimal receiptRequiredAbove,
                               int maxAgeDays,
                               Map<String, BigDecimal> limits) {
}
