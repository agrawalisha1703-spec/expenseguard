package com.resilientops.expenseguard.audit;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Audit record stored in MongoDB (schema-flexible: violations list varies per expense). */
@Document("audits")
@Getter
@Setter
@NoArgsConstructor
public class AuditRecord {
    @Id
    private String id;

    @Indexed(unique = true)          // one audit per expense -> re-audits are idempotent
    private Long expenseId;

    @Indexed
    private String receiptFingerprint; // employee + receiptId, used for duplicate-receipt detection

    private String employeeId;
    private String category;
    private BigDecimal amount;
    private String result;            // PASSED | FLAGGED
    private List<String> violations;
    private Instant auditedAt;
}
