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

// THE INBOX — listens for incoming RabbitMQ messages from Approval and Reimbursement Services
// Updates the expense status whenever something happens downstream
@Slf4j
@Component
@RequiredArgsConstructor
public class StatusEventListener {

    private final ObjectMapper mapper;      // converts JSON message to Java object
    private final ExpenseService expenses;  // the brain — calls updateStatus()
    private final ProcessedEventRepository processed; // tracks already-processed messages (avoid duplicates)

    // @RabbitListener — this method is called automatically whenever a message arrives in the queue
    @Transactional
    @RabbitListener(queues = RabbitConfig.QUEUE)
    public void onEvent(Message message) throws Exception {
        JsonNode e = mapper.readTree(message.getBody()); // parse the JSON message
        String eventId = e.path("eventId").asText();     // get the unique message ID

        // Check if we already processed this message before (idempotent consumer)
        // This prevents processing the same message twice if RabbitMQ redelivers it
        if (processed.existsById(eventId)) {
            log.info("Duplicate event {} ignored (idempotent consumer)", eventId);
            return; // already handled — skip
        }

        long expenseId = e.path("expenseId").asLong(); // which expense is this about?
        String type = e.path("eventType").asText();    // what happened?

        // Handle different event types and update expense status accordingly
        switch (type) {
            // Approval Service said APPROVED or REJECTED → update expense status
            case "approval.decided" -> expenses.updateStatus(expenseId,
                    "APPROVED".equals(e.path("decision").asText()) ? ExpenseStatus.APPROVED : ExpenseStatus.REJECTED,
                    e.path("comment").asText(null));

            // Reimbursement Service said payment is done → update to REIMBURSED
            case "reimbursement.completed" -> expenses.updateStatus(expenseId, ExpenseStatus.REIMBURSED, null);

            // Reimbursement Service said payment failed → send back for re-approval
            case "reimbursement.failed" -> expenses.updateStatus(expenseId, ExpenseStatus.AUDITED,
                    "Reimbursement failed, sent back for approval: " + e.path("reason").asText());

            default -> log.debug("Ignoring event type {}", type); // unknown event — ignore
        }

        // Mark this message as processed so we never handle it twice
        processed.save(new ProcessedEvent(eventId));
        log.info("Applied {} for expense {}", type, expenseId);
    }
}
