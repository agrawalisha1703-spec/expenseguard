package com.resilientops.expenseguard.expense.messaging;

import com.resilientops.expenseguard.expense.domain.OutboxEvent;
import com.resilientops.expenseguard.expense.domain.OutboxEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

// THE POSTMAN — picks up messages from the outbox table and delivers them to RabbitMQ
// This implements the Outbox Pattern — messages are saved to DB first, then sent here
// If RabbitMQ is down, messages stay safely in DB and are retried next cycle
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxRelay {

    // talks to the outbox_events table in the database
    private final OutboxEventRepository outbox;
    // the RabbitMQ sender
    private final RabbitTemplate rabbit;

    // Runs automatically on a timer (every few seconds) — checks for unsent messages
    @Scheduled(fixedDelayString = "${outbox.poll-interval-ms}")
    public void publishPending() {
        // Find up to 50 messages that have NOT been sent yet (published = false)
        for (OutboxEvent e : outbox.findTop50ByPublishedFalseOrderByCreatedAtAsc()) {
            try {
                // Build the RabbitMQ message with the event data
                var msg = MessageBuilder.withBody(e.getPayload().getBytes(StandardCharsets.UTF_8))
                        .setContentType("application/json")  // it's a JSON message
                        .setMessageId(e.getEventId())         // unique ID to prevent duplicates
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT) // survive RabbitMQ restart
                        .build();
                // Send the message to RabbitMQ exchange with the correct routing key
                rabbit.send(RabbitConfig.EXCHANGE, e.getRoutingKey(), msg);
                // Mark as sent so we don't send it again
                e.setPublished(true);
                e.setPublishedAt(Instant.now());
                outbox.save(e);
                log.info("Outbox relayed event {} ({})", e.getEventId(), e.getRoutingKey());
            } catch (Exception ex) {
                // RabbitMQ is down — stop trying, messages are safe in DB, retry next cycle
                log.warn("Broker unavailable, {} outbox events waiting: {}", outbox.countByPublishedFalse(), ex.getMessage());
                return;
            }
        }
    }
}
