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

/** Relays unpublished outbox rows to RabbitMQ. If the broker is down, rows stay and are retried next poll. */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxRelay {

    private final OutboxEventRepository outbox;
    private final RabbitTemplate rabbit;

    @Scheduled(fixedDelayString = "${outbox.poll-interval-ms}")
    public void publishPending() {
        for (OutboxEvent e : outbox.findTop50ByPublishedFalseOrderByCreatedAtAsc()) {
            try {
                var msg = MessageBuilder.withBody(e.getPayload().getBytes(StandardCharsets.UTF_8))
                        .setContentType("application/json")
                        .setMessageId(e.getEventId())
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                        .build();
                rabbit.send(RabbitConfig.EXCHANGE, e.getRoutingKey(), msg);
                e.setPublished(true);
                e.setPublishedAt(Instant.now());
                outbox.save(e);
                log.info("Outbox relayed event {} ({})", e.getEventId(), e.getRoutingKey());
            } catch (Exception ex) {
                log.warn("Broker unavailable, {} outbox events waiting: {}", outbox.countByPublishedFalse(), ex.getMessage());
                return; // stop this cycle, keep ordering
            }
        }
    }
}
