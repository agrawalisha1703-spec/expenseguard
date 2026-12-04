package com.resilientops.expenseguard.expense.api;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.LocalDate;

public record CreateExpenseRequest(
        @NotBlank String employeeId,
        @NotBlank String title,
        @NotBlank String category,
        @NotNull @DecimalMin("0.01") BigDecimal amount,
        @NotBlank @Size(min = 3, max = 3) String currency,
        @NotBlank String receiptId,
        @NotNull @PastOrPresent LocalDate expenseDate) {
}
