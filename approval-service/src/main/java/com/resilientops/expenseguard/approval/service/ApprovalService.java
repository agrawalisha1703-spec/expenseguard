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

@Slf4j
@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final ApprovalTaskRepository tasks;
    private final OutboxEventRepository outbox;
    private final ObjectMapper mapper;

    @Value("${approval.auto-approve-limit}")
    private BigDecimal autoApproveLimit;

    /** Handles expense.audited: create a task; clean low-value claims are auto-approved. */
    @Transactional
    public void onExpenseAudited(JsonNode e) {
        long expenseId = e.path("expenseId").asLong();
        if (tasks.findByExpenseId(expenseId).isPresent()) {
            return; // already have a task for this expense
        }
        ApprovalTask t = new ApprovalTask();
        t.setExpenseId(expenseId);
        t.setEmployeeId(e.path("employeeId").asText());
        t.setTitle(e.path("title").asText());
        t.setCategory(e.path("category").asText());
        t.setAmount(new BigDecimal(e.path("amount").asText("0")));
        t.setCurrency(e.path("currency").asText());
        t.setFlagged(e.path("flagged").asBoolean());
        t.setAuditViolations(e.path("violations").toString());
        t.setStatus(ApprovalTask.Status.PENDING);
        tasks.save(t);

        if (!t.isFlagged() && t.getAmount().compareTo(autoApproveLimit) <= 0) {
            decideInternal(t, true, "system-auto", "Auto-approved: compliant and within " + autoApproveLimit);
        }
    }

    /** Saga compensation: payout failed -> re-open the task for a human to review. */
    @Transactional
    public void onReimbursementFailed(JsonNode e) {
        tasks.findByExpenseId(e.path("expenseId").asLong()).ifPresent(t -> {
            t.setStatus(ApprovalTask.Status.PENDING);
            t.setComment("Re-opened: reimbursement failed (" + e.path("reason").asText() + ")");
            t.setDecidedAt(null);
            tasks.save(t);
            log.warn("Compensation: approval task for expense {} re-opened", t.getExpenseId());
        });
    }

    @Transactional
    public ApprovalTask decide(Long taskId, boolean approve, String approver, String comment) {
        ApprovalTask t = tasks.findById(taskId)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Task " + taskId + " not found"));
        if (t.getStatus() != ApprovalTask.Status.PENDING) {
            throw new ResponseStatusException(CONFLICT, "Task already " + t.getStatus());
        }
        return decideInternal(t, approve, approver, comment);
    }

    private ApprovalTask decideInternal(ApprovalTask t, boolean approve, String approver, String comment) {
        t.setStatus(approve ? ApprovalTask.Status.APPROVED : ApprovalTask.Status.REJECTED);
        t.setApprover(approver);
        t.setComment(comment);
        t.setDecidedAt(Instant.now());
        tasks.save(t);

        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("eventId", UUID.randomUUID().toString());
        ev.put("eventType", "approval.decided");
        ev.put("occurredAt", Instant.now().toString());
        ev.put("expenseId", t.getExpenseId());
        ev.put("employeeId", t.getEmployeeId());
        ev.put("amount", t.getAmount());
        ev.put("currency", t.getCurrency());
        ev.put("decision", t.getStatus().name());
        ev.put("approver", approver);
        ev.put("comment", comment);
        try {
            outbox.save(new OutboxEvent((String) ev.get("eventId"), "approval.decided", mapper.writeValueAsString(ev)));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
        log.info("Expense {} {} by {}", t.getExpenseId(), t.getStatus(), approver);
        return t;
    }

    public List<ApprovalTask> list(ApprovalTask.Status status) {
        return status == null ? tasks.findAll() : tasks.findByStatusOrderByIdAsc(status);
    }
}
