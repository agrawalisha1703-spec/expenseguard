package com.resilientops.expenseguard.audit;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

// THE RULE CHECKER — checks if an expense follows company policy
// Called by AuditController when Expense Service makes a REST call to POST /audits
@Service
@RequiredArgsConstructor
public class PolicyEngine {

    // policy limits loaded from application.yml e.g. MEALS=3000, TRAVEL=50000
    private final PolicyProperties policy;
    // talks to MongoDB — saves and finds audit records
    private final AuditRecordRepository repo;

    // CHAOS_DELAY — used only for circuit breaker demo to simulate a slow response
    // Set CHAOS_DELAY_MS=3000 in .env to make this service respond slowly (triggers circuit breaker)
    @Value("${chaos.delay-ms:0}")
    private long chaosDelayMs;

    // Main method — checks all policy rules for one expense and returns PASSED or FLAGGED
    public AuditRecord audit(AuditRequest req) {
        simulateLatency(); // only for demo — introduces artificial delay if CHAOS_DELAY_MS is set

        // If we already audited this expense before, return the saved result (idempotent)
        var existing = repo.findByExpenseId(req.expenseId());
        if (existing.isPresent()) {
            return existing.get(); // don't audit the same expense twice
        }

        List<String> violations = new ArrayList<>(); // list of policy violations found
        String category = req.category().toUpperCase(); // e.g. MEALS, TRAVEL
        // Get the spending limit for this category e.g. MEALS → 3000
        BigDecimal limit = policy.limits().getOrDefault(category, policy.limits().get("OTHER"));

        // RULE 1: Currency must be INR (foreign currency needs finance review)
        if (!policy.currency().equalsIgnoreCase(req.currency())) {
            violations.add("Currency " + req.currency() + " requires finance conversion review");
        }

        // RULE 2: Amount must not exceed category limit e.g. MEALS cannot exceed ₹3000
        if (req.amount().compareTo(limit) > 0) {
            violations.add("Amount " + req.amount() + " exceeds " + category + " limit of " + limit);
        }

        // RULE 3: Receipt is required for amounts above a threshold
        if ((req.receiptId() == null || req.receiptId().isBlank())
                && req.amount().compareTo(policy.receiptRequiredAbove()) > 0) {
            violations.add("Receipt required for amounts above " + policy.receiptRequiredAbove());
        }

        // RULE 4: Claim cannot be too old — must be submitted within allowed days
        long age = ChronoUnit.DAYS.between(req.expenseDate(), LocalDate.now());
        if (age > policy.maxAgeDays()) {
            violations.add("Claim submitted " + age + " days after expense (max " + policy.maxAgeDays() + ")");
        }

        // RULE 5: Duplicate receipt check — same employee cannot claim the same receipt twice
        String fingerprint = req.employeeId() + ":" + req.receiptId(); // unique key: employee + receipt
        if (req.receiptId() != null && repo.existsByReceiptFingerprintAndExpenseIdNot(fingerprint, req.expenseId())) {
            violations.add("Duplicate receipt " + req.receiptId() + " already claimed by this employee");
        }

        // Build and save the audit record to MongoDB
        AuditRecord rec = new AuditRecord();
        rec.setExpenseId(req.expenseId());
        rec.setEmployeeId(req.employeeId());
        rec.setCategory(category);
        rec.setAmount(req.amount());
        rec.setReceiptFingerprint(fingerprint);
        rec.setViolations(violations);
        // If no violations found → PASSED, otherwise → FLAGGED
        rec.setResult(violations.isEmpty() ? "PASSED" : "FLAGGED");
        rec.setAuditedAt(Instant.now());
        return repo.save(rec); // save to MongoDB and return result
    }

    // Introduces artificial delay — only used during circuit breaker demo
    private void simulateLatency() {
        if (chaosDelayMs > 0) {
            try {
                Thread.sleep(chaosDelayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
