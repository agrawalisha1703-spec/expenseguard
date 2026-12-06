package com.resilientops.expenseguard.approval.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resilientops.expenseguard.approval.domain.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

// THE MANAGER — decides whether to approve or reject an expense
// Listens for RabbitMQ messages, auto-approves small clean claims, queues big ones for humans
@Slf4j
@Service
@RequiredArgsConstructor
public class ApprovalService {

    // talks to approval_tasks table in PostgreSQL
    private final ApprovalTaskRepository tasks;
    // stores outgoing RabbitMQ messages in DB (Outbox Pattern)
    private final OutboxEventRepository outbox;
    private final ObjectMapper mapper;

    // auto-approve limit loaded from ConfigMap — set to ₹2000
    // claims under this amount are approved automatically without human review
    @Value("${approval.auto-approve-limit}")
    private BigDecimal autoApproveLimit;

    // Called when RabbitMQ delivers an "expense.audited" message from Expense Service
    // Creates an approval task and auto-approves if eligible
    @Transactional
    public void onExpenseAudited(JsonNode e) {
        long expenseId = e.path("expenseId").asLong();

        // Don't create duplicate tasks if this message is delivered twice
        if (tasks.findByExpenseId(expenseId).isPresent()) {
            return;
        }

        // Create a new approval task with all expense details
        ApprovalTask t = new ApprovalTask();
        t.setExpenseId(expenseId);
        t.setEmployeeId(e.path("employeeId").asText());
        t.setTitle(e.path("title").asText());
        t.setCategory(e.path("category").asText());
        t.setAmount(new BigDecimal(e.path("amount").asText("0")));
        t.setCurrency(e.path("currency").asText());
        t.setFlagged(e.path("flagged").asBoolean()); // was it flagged by audit?
        t.setAuditViolations(e.path("violations").toString());
        t.setStatus(ApprovalTask.Status.PENDING);
        tasks.save(t);

        // AUTO-APPROVE: if amount <= ₹2000 AND not flagged → approve immediately, no human needed
        if (!t.isFlagged() && t.getAmount().compareTo(autoApproveLimit) <= 0) {
            decideInternal(t, true, "system-auto", "Auto-approved: compliant and within " + autoApproveLimit);
        }
        // If flagged or amount > ₹2000 → task stays PENDING for human manager to review
    }

    // SAGA COMPENSATION — called when Reimbursement Service fails to pay
    // Re-opens the approval task so a human can investigate and retry
    @Transactional
    public void onReimbursementFailed(JsonNode e) {
        tasks.findByExpenseId(e.path("expenseId").asLong()).ifPresent(t -> {
            t.setStatus(ApprovalTask.Status.PENDING); // re-open the task
            t.setComment("Re-opened: reimbursement failed (" + e.path("reason").asText() + ")");
            t.setDecidedAt(null);
            tasks.save(t);
            log.warn("Compensation: approval task for expense {} re-opened", t.getExpenseId());
        });
    }

    // Called via API when a human manager manually approves or rejects a task
    @Transactional
    public ApprovalTask decide(Long taskId, boolean approve, String approver, String comment) {
        ApprovalTask t = tasks.findById(taskId)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Task " + taskId + " not found"));
        if (t.getStatus() != ApprovalTask.Status.PENDING) {
            throw new ResponseStatusException(CONFLICT, "Task already " + t.getStatus()); // can't decide twice
        }
        return decideInternal(t, approve, approver, comment);
    }

    // Internal method — updates task status and fires "approval.decided" message to RabbitMQ
    private ApprovalTask decideInternal(ApprovalTask t, boolean approve, String approver, String comment) {
        // Update task status to APPROVED or REJECTED
        t.setStatus(approve ? ApprovalTask.Status.APPROVED : ApprovalTask.Status.REJECTED);
        t.setApprover(approver);   // who approved/rejected (or "system-auto")
        t.setComment(comment);
        t.setDecidedAt(Instant.now());
        tasks.save(t);

        // Build the "approval.decided" message to send to Reimbursement Service via RabbitMQ
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("eventId", UUID.randomUUID().toString());
        ev.put("eventType", "approval.decided");
        ev.put("occurredAt", Instant.now().toString());
        ev.put("expenseId", t.getExpenseId());
        ev.put("employeeId", t.getEmployeeId());
        ev.put("amount", t.getAmount());
        ev.put("currency", t.getCurrency());
        ev.put("decision", t.getStatus().name()); // APPROVED or REJECTED
        ev.put("approver", approver);
        ev.put("comment", comment);
        try {
            // Save to outbox table — OutboxRelay will send it to RabbitMQ
            outbox.save(new OutboxEvent((String) ev.get("eventId"), "approval.decided", mapper.writeValueAsString(ev)));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
        log.info("Expense {} {} by {}", t.getExpenseId(), t.getStatus(), approver);
        return t;
    }

    // Returns all approval tasks — used by GET /approvals
    public List<ApprovalTask> list(ApprovalTask.Status status) {
        return status == null ? tasks.findAll() : tasks.findByStatusOrderByIdAsc(status);
    }
}
