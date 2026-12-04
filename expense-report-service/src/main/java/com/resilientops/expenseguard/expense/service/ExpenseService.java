package com.resilientops.expenseguard.expense.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resilientops.expenseguard.expense.api.CreateExpenseRequest;
import com.resilientops.expenseguard.expense.audit.AuditResult;
import com.resilientops.expenseguard.expense.audit.PolicyAuditClient;
import com.resilientops.expenseguard.expense.domain.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.http.HttpStatus.NOT_FOUND;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExpenseService {

    private final ExpenseReportRepository reports;
    private final OutboxEventRepository outbox;
    private final PolicyAuditClient auditClient;
    private final TransactionTemplate tx;
    private final ObjectMapper mapper;

    /** Submit an expense. The remote audit call happens OUTSIDE any DB transaction. */
    public ExpenseReport submit(CreateExpenseRequest req) {
        ExpenseReport saved = tx.execute(s -> {
            ExpenseReport r = new ExpenseReport();
            r.setEmployeeId(req.employeeId());
            r.setTitle(req.title());
            r.setCategory(req.category().toUpperCase());
            r.setAmount(req.amount());
            r.setCurrency(req.currency().toUpperCase());
            r.setReceiptId(req.receiptId());
            r.setExpenseDate(req.expenseDate());
            r.setStatus(ExpenseStatus.SUBMITTED);
            return reports.save(r);
        });
        return applyAudit(saved.getId(), auditClient.audit(saved));
    }

    /** Graceful-degradation recovery: re-audit AUDIT_PENDING reports once Policy Audit is back. */
    @Scheduled(fixedDelayString = "${audit-retry.interval-ms}", initialDelay = 20000)
    public void retryPendingAudits() {
        for (ExpenseReport r : reports.findTop20ByStatusOrderByIdAsc(ExpenseStatus.AUDIT_PENDING)) {
            AuditResult result = auditClient.audit(r);
            if (result.isPending()) {
                return; // still down (or breaker open) - try next cycle
            }
            applyAudit(r.getId(), result);
            log.info("Recovered: expense {} re-audited -> {}", r.getId(), result.result());
        }
    }

    private ExpenseReport applyAudit(Long id, AuditResult result) {
        return tx.execute(s -> {
            ExpenseReport r = reports.findById(id).orElseThrow();
            r.setAuditRemarks(String.join("; ", result.violations() == null ? List.of() : result.violations()));
            if (result.isPending()) {
                r.setStatus(ExpenseStatus.AUDIT_PENDING);
                return reports.save(r);
            }
            boolean flagged = "FLAGGED".equals(result.result());
            r.setStatus(flagged ? ExpenseStatus.FLAGGED : ExpenseStatus.AUDITED);
            reports.save(r);

            Map<String, Object> event = baseEvent("expense.audited");
            event.put("expenseId", r.getId());
            event.put("employeeId", r.getEmployeeId());
            event.put("title", r.getTitle());
            event.put("category", r.getCategory());
            event.put("amount", r.getAmount());
            event.put("currency", r.getCurrency());
            event.put("flagged", flagged);
            event.put("violations", result.violations());
            writeOutbox(event); // same transaction as the status change
            return r;
        });
    }

    @Transactional
    public void updateStatus(Long expenseId, ExpenseStatus status, String remarks) {
        reports.findById(expenseId).ifPresent(r -> {
            r.setStatus(status);
            if (remarks != null && !remarks.isBlank()) {
                r.setAuditRemarks(remarks);
            }
            reports.save(r);
        });
    }

    public ExpenseReport get(Long id) {
        return reports.findById(id).orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Expense " + id + " not found"));
    }

    public List<ExpenseReport> list(String employeeId) {
        return employeeId == null ? reports.findAll() : reports.findByEmployeeIdOrderByIdDesc(employeeId);
    }

    private Map<String, Object> baseEvent(String type) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("eventId", UUID.randomUUID().toString());
        e.put("eventType", type);
        e.put("occurredAt", Instant.now().toString());
        return e;
    }

    private void writeOutbox(Map<String, Object> event) {
        try {
            outbox.save(new OutboxEvent((String) event.get("eventId"), (String) event.get("eventType"),
                    mapper.writeValueAsString(event)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
