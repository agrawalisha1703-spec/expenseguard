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

// THE BRAIN of Expense Service — all business logic lives here
//ExpenseService is the brain of the Expense Service. 
// It handles 4 things — submitting new expenses, applying audit results, retrying AUDIT_PENDING expenses every 15 seconds automatically, and updating status when reimbursement is complete.
@Slf4j
@Service
@RequiredArgsConstructor
public class ExpenseService {

    // talks to the expense database (save, find, list expenses)
    private final ExpenseReportRepository reports;
    // stores outgoing RabbitMQ messages in DB before sending (Outbox Pattern)
    private final OutboxEventRepository outbox;
    // makes the REST call to Policy Audit Service (has circuit breaker)
    private final PolicyAuditClient auditClient;
    // runs database operations as a transaction (all-or-nothing)
    private final TransactionTemplate tx;
    // converts Java objects to JSON
    private final ObjectMapper mapper;

    // STEP 1: Called when employee submits an expense via POST /expenses
    public ExpenseReport submit(CreateExpenseRequest req) {
        // Save the expense to database first with status SUBMITTED
        ExpenseReport saved = tx.execute(s -> {
            ExpenseReport r = new ExpenseReport();
            r.setEmployeeId(req.employeeId());   // who submitted it
            r.setTitle(req.title());              // description e.g. "Team lunch"
            r.setCategory(req.category().toUpperCase()); // MEALS, TRAVEL etc.
            r.setAmount(req.amount());            // how much e.g. 800
            r.setCurrency(req.currency().toUpperCase()); // INR
            r.setReceiptId(req.receiptId());      // receipt number
            r.setExpenseDate(req.expenseDate());  // when was the expense
            r.setStatus(ExpenseStatus.SUBMITTED); // initial status
            return reports.save(r);               // save to database
        });
        // Now call Audit Service via REST (phone call) and apply the result
        return applyAudit(saved.getId(), auditClient.audit(saved));
    }

    // BACKGROUND JOB: Runs every 15 seconds automatically
    // Finds all AUDIT_PENDING expenses and retries them once Audit Service recovers
    @Scheduled(fixedDelayString = "${audit-retry.interval-ms}", initialDelay = 20000)
    public void retryPendingAudits() {
        // Get up to 20 expenses that are still waiting to be audited
        for (ExpenseReport r : reports.findTop20ByStatusOrderByIdAsc(ExpenseStatus.AUDIT_PENDING)) {
            AuditResult result = auditClient.audit(r); // try calling Audit Service again
            if (result.isPending()) {
                return; // Audit Service still down — stop and try again next cycle
            }
            applyAudit(r.getId(), result); // Audit Service is back — process this expense
            log.info("Recovered: expense {} re-audited -> {}", r.getId(), result.result());
        }
    }

    // STEP 2: Takes the audit result and updates the expense status accordingly
    private ExpenseReport applyAudit(Long id, AuditResult result) {
        return tx.execute(s -> {
            ExpenseReport r = reports.findById(id).orElseThrow(); // find the expense
            // Save any violation messages e.g. "Amount exceeds MEALS limit"
            r.setAuditRemarks(String.join("; ", result.violations() == null ? List.of() : result.violations()));

            // If Audit Service was down (circuit breaker fallback) → save as AUDIT_PENDING and stop
            if (result.isPending()) {
                r.setStatus(ExpenseStatus.AUDIT_PENDING);
                return reports.save(r);
            }

            // Check if audit result is FLAGGED (policy violation) or PASSED
            boolean flagged = "FLAGGED".equals(result.result());
            r.setStatus(flagged ? ExpenseStatus.FLAGGED : ExpenseStatus.AUDITED);
            reports.save(r); // update status in database

            // Build the RabbitMQ message to send to Approval Service
            Map<String, Object> event = baseEvent("expense.audited");
            event.put("expenseId", r.getId());
            event.put("employeeId", r.getEmployeeId());
            event.put("title", r.getTitle());
            event.put("category", r.getCategory());
            event.put("amount", r.getAmount());
            event.put("currency", r.getCurrency());
            event.put("flagged", flagged);          // was it flagged?
            event.put("violations", result.violations()); // what were the violations?
            writeOutbox(event); // save message to outbox table — OutboxRelay will send it to RabbitMQ
            return r;
        });
    }

    // Called when RabbitMQ message arrives from Reimbursement Service saying "payment done/failed"
    // Updates the expense status to REIMBURSED or back to FLAGGED
    @Transactional
    public void updateStatus(Long expenseId, ExpenseStatus status, String remarks) {
        reports.findById(expenseId).ifPresent(r -> {
            r.setStatus(status); // e.g. REIMBURSED
            if (remarks != null && !remarks.isBlank()) {
                r.setAuditRemarks(remarks);
            }
            reports.save(r); // save updated status to database
        });
    }

    // Returns one expense by its ID — used by GET /expenses/{id}
    public ExpenseReport get(Long id) {
        return reports.findById(id).orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Expense " + id + " not found"));
    }

    // Returns all expenses or filtered by employee — used by GET /expenses
    public List<ExpenseReport> list(String employeeId) {
        return employeeId == null ? reports.findAll() : reports.findByEmployeeIdOrderByIdDesc(employeeId);
    }

    // Creates the base structure of a RabbitMQ message with a unique ID and timestamp
    private Map<String, Object> baseEvent(String type) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("eventId", UUID.randomUUID().toString()); // unique ID for this message
        e.put("eventType", type);                        // e.g. "expense.audited"
        e.put("occurredAt", Instant.now().toString());   // when it happened
        return e;
    }

    // Saves the RabbitMQ message to the outbox_events table in the database
    // OutboxRelay.java will pick it up and send it to RabbitMQ
    private void writeOutbox(Map<String, Object> event) {
        try {
            outbox.save(new OutboxEvent((String) event.get("eventId"), (String) event.get("eventType"),
                    mapper.writeValueAsString(event))); // convert to JSON and save
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
