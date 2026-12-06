package com.resilientops.expenseguard.approval.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resilientops.expenseguard.approval.domain.ProcessedEvent;
import com.resilientops.expenseguard.approval.domain.ProcessedEventRepository;
import com.resilientops.expenseguard.approval.service.ApprovalService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// APPROVAL SERVICE — RabbitMQ LISTENER
// This class listens on the Approval Service's queue.
// When a message arrives from RabbitMQ, this method runs automatically.
// It handles 2 types of messages:
//   "expense.audited"      → audit is done, now decide approval
//   "reimbursement.failed" → payment failed, re-open approval (saga compensation)
@Slf4j
@Component
@RequiredArgsConstructor
public class ExpenseEventListener {

    private final ObjectMapper mapper;
    private final ApprovalService service;      // the actual business logic
    private final ProcessedEventRepository processed; // tracks already-handled events

    // @RabbitListener — Spring automatically calls this method when a message arrives on this queue
    @Transactional
    @RabbitListener(queues = RabbitConfig.QUEUE)
    public void onEvent(Message message) throws Exception {
        JsonNode e = mapper.readTree(message.getBody()); // convert JSON bytes to Java object
        String eventId = e.path("eventId").asText();     // unique ID of this message

        // IDEMPOTENCY CHECK — if we already processed this exact message before, skip it
        // RabbitMQ can deliver the same message more than once, so we must check
        if (processed.existsById(eventId)) {
            log.info("Duplicate event {} ignored (idempotent consumer)", eventId);
            return;
        }

        // Route to the right handler based on what type of event this is
        switch (e.path("eventType").asText()) {
            case "expense.audited"       -> service.onExpenseAudited(e);      // audit done → check if auto-approve
            case "reimbursement.failed"  -> service.onReimbursementFailed(e); // payment failed → re-open task
            default -> log.debug("Ignoring {}", e.path("eventType").asText());
        }

        // Mark this message as processed so we don't handle it again if redelivered
        processed.save(new ProcessedEvent(eventId));
    }
}
