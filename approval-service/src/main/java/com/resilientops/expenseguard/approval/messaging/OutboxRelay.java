package com.resilientops.expenseguard.approval.messaging;

import com.resilientops.expenseguard.approval.domain.OutboxEvent;
import com.resilientops.expenseguard.approval.domain.OutboxEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

// OUTBOX RELAY — APPROVAL SERVICE
// This is the postman that actually sends saved messages to RabbitMQ.
// OUTBOX PATTERN: When ApprovalService decides approve/reject, it saves the message to the
// outbox_events table in the DB (same transaction as the business data).
// This relay runs every 2 seconds, picks up unsent messages, and sends them to RabbitMQ.
// If RabbitMQ is down: messages stay in DB, no data lost. They are sent when RabbitMQ comes back.
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxRelay {

    private final OutboxEventRepository outbox; // reads unsent messages from DB
    private final RabbitTemplate rabbit;        // sends messages to RabbitMQ

    // Runs automatically every 2 seconds (configured in application.yml as outbox.poll-interval-ms)
    @Scheduled(fixedDelayString = "${outbox.poll-interval-ms}")
    public void publishPending() {
        // Find up to 50 messages that have not been sent yet (published=false)
        for (OutboxEvent e : outbox.findTop50ByPublishedFalseOrderByCreatedAtAsc()) {
            try {
                // Build the RabbitMQ message with the JSON payload
                var msg = MessageBuilder.withBody(e.getPayload().getBytes(StandardCharsets.UTF_8))
                        .setContentType("application/json")
                        .setMessageId(e.getEventId())              // unique ID for deduplication
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT) // survive RabbitMQ restart
                        .build();
                // Send to RabbitMQ exchange — routing key determines which queue receives it
                rabbit.send(RabbitConfig.EXCHANGE, e.getRoutingKey(), msg);
                // Mark as sent so we don't send again
                e.setPublished(true);
                e.setPublishedAt(Instant.now());
                outbox.save(e);
                log.info("Outbox relayed event {} ({})", e.getEventId(), e.getRoutingKey());
            } catch (Exception ex) {
                // RabbitMQ unavailable — stop this cycle, messages stay in DB for next cycle
                log.warn("Broker unavailable, {} outbox events waiting: {}", outbox.countByPublishedFalse(), ex.getMessage());
                return;
            }
        }
    }
}
