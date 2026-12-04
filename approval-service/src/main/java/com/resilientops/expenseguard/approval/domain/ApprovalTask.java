package com.resilientops.expenseguard.approval.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "approval_tasks")
@Getter
@Setter
@NoArgsConstructor
public class ApprovalTask {

    public enum Status { PENDING, APPROVED, REJECTED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)   // one task per expense -> duplicate events can't create two
    private Long expenseId;

    @Column(nullable = false)
    private String employeeId;

    private String title;
    private String category;

    @Column(precision = 12, scale = 2)
    private BigDecimal amount;

    private String currency;
    private boolean flagged;

    @Column(length = 2000)
    private String auditViolations;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    private String approver;

    @Column(length = 1000)
    private String comment;

    /** Optimistic locking: two managers deciding the same task concurrently -> only one wins. */
    @Version
    private Long version;

    private Instant createdAt;
    private Instant decidedAt;

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }
}
