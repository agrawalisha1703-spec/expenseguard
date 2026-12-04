package com.resilientops.expenseguard.reimbursement.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/** Payout ledger. The UNIQUE constraint on expenseId is the final guarantee that a claim is paid exactly once. */
@Entity
@Table(name = "payouts", uniqueConstraints = @UniqueConstraint(name = "uk_payout_expense", columnNames = "expenseId"))
@Getter
@Setter
@NoArgsConstructor
public class Payout {

    public enum Status { PAID, FAILED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long expenseId;

    @Column(nullable = false)
    private String employeeId;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    private String currency;

    @Enumerated(EnumType.STRING)
    private Status status;

    private String bankReference;
    private String failureReason;
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }
}
