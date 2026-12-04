package com.resilientops.expenseguard.audit;

import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface AuditRecordRepository extends MongoRepository<AuditRecord, String> {
    Optional<AuditRecord> findByExpenseId(Long expenseId);

    boolean existsByReceiptFingerprintAndExpenseIdNot(String fingerprint, Long expenseId);

    List<AuditRecord> findByResult(String result);
}
