package com.resilientops.expenseguard.audit;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;

public record AuditRequest(@NotNull Long expenseId,
                           @NotBlank String employeeId,
                           @NotBlank String category,
                           @NotNull BigDecimal amount,
                           @NotBlank String currency,
                           String receiptId,
                           @NotNull LocalDate expenseDate) {
}
