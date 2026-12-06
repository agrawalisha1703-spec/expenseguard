package com.resilientops.expenseguard.reimbursement.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resilientops.expenseguard.reimbursement.domain.ProcessedEvent;
import com.resilientops.expenseguard.reimbursement.domain.ProcessedEventRepository;
import com.resilientops.expenseguard.reimbursement.service.PayoutService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

// REIMBURSEMENT SERVICE — RabbitMQ LISTENER
// Listens for "approval.decided" messages from Approval Service.
// When a manager approves an expense, this fires and triggers the payment.
// If the decision is REJECTED, it does nothing (no payment).
@Slf4j
@Component
@RequiredArgsConstructor
public class ApprovalEventListener {

    private final ObjectMapper mapper;
    private final PayoutService payoutService; // the payment logic
    private final ProcessedEventRepository processed; // tracks already-handled events

    // @RabbitListener — runs automatically when a message arrives on this queue
    @Transactional
    @RabbitListener(queues = RabbitConfig.QUEUE)
    public void onApprovalDecided(Message message) throws Exception {
        JsonNode e = mapper.readTree(message.getBody()); // parse the JSON message
        String eventId = e.path("eventId").asText();     // unique ID of this message

        // IDEMPOTENCY CHECK — same message could arrive twice; skip if already processed
        if (processed.existsById(eventId)) {
            log.info("Duplicate event {} ignored (idempotent consumer)", eventId);
            return;
        }

        // Only pay if the decision is APPROVED. REJECTED → no payment, just mark as done.
        if ("APPROVED".equals(e.path("decision").asText())) {
            long expenseId = e.path("expenseId").asLong();
            // Call PayoutService.pay() — this does the 3-layer duplicate payment check
            payoutService.pay(
                "expense-" + expenseId,                      // idempotency key (unique per expense)
                expenseId,                                    // expense ID
                e.path("employeeId").asText(),               // who gets paid
                new BigDecimal(e.path("amount").asText()),   // how much
                e.path("currency").asText()                  // INR
            );
        }

        // Mark message as processed so we never pay the same expense twice from duplicate messages
        processed.save(new ProcessedEvent(eventId));
    }
}
