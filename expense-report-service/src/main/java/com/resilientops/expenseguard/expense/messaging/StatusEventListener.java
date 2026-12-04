package com.resilientops.expenseguard.expense.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resilientops.expenseguard.expense.domain.ExpenseStatus;
import com.resilientops.expenseguard.expense.domain.ProcessedEvent;
import com.resilientops.expenseguard.expense.domain.ProcessedEventRepository;
import com.resilientops.expenseguard.expense.service.ExpenseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Keeps the expense status in sync with approval / reimbursement events (eventual consistency). */
@Slf4j
@Component
@RequiredArgsConstructor
public class StatusEventListener {

    private final ObjectMapper mapper;
    private final ExpenseService expenses;
    private final ProcessedEventRepository processed;

    @Transactional
    @RabbitListener(queues = RabbitConfig.QUEUE)
    public void onEvent(Message message) throws Exception {
        JsonNode e = mapper.readTree(message.getBody());
        String eventId = e.path("eventId").asText();
        if (processed.existsById(eventId)) {
            log.info("Duplicate event {} ignored (idempotent consumer)", eventId);
            return;
        }
        long expenseId = e.path("expenseId").asLong();
        String type = e.path("eventType").asText();
        switch (type) {
            case "approval.decided" -> expenses.updateStatus(expenseId,
                    "APPROVED".equals(e.path("decision").asText()) ? ExpenseStatus.APPROVED : ExpenseStatus.REJECTED,
                    e.path("comment").asText(null));
            case "reimbursement.completed" -> expenses.updateStatus(expenseId, ExpenseStatus.REIMBURSED, null);
            case "reimbursement.failed" -> expenses.updateStatus(expenseId, ExpenseStatus.AUDITED,
                    "Reimbursement failed, sent back for approval: " + e.path("reason").asText());
            default -> log.debug("Ignoring event type {}", type);
        }
        processed.save(new ProcessedEvent(eventId));
        log.info("Applied {} for expense {}", type, expenseId);
    }
}
