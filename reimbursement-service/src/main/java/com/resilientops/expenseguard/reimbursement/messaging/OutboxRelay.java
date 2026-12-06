package com.resilientops.expenseguard.reimbursement.messaging;

import com.resilientops.expenseguard.reimbursement.domain.OutboxEvent;
import com.resilientops.expenseguard.reimbursement.domain.OutboxEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

// OUTBOX RELAY — REIMBURSEMENT SERVICE
// Same as approval-service OutboxRelay — sends saved messages to RabbitMQ.
// When PayoutService pays (or fails to pay), it saves "reimbursement.completed" or
// "reimbursement.failed" to the outbox_events table.
// This relay picks them up every 2 seconds and delivers them to RabbitMQ.
// If RabbitMQ is down: messages wait in DB, nothing is lost.
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxRelay {

    private final OutboxEventRepository outbox; // reads unsent messages from DB
    private final RabbitTemplate rabbit;        // sends messages to RabbitMQ

    // Runs automatically every 2 seconds (configured in application.yml)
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
                // Send to RabbitMQ — routing key routes to the correct queue
                rabbit.send(RabbitConfig.EXCHANGE, e.getRoutingKey(), msg);
                // Mark as sent so we don't send it again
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
