package com.resilientops.expenseguard.reimbursement.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Transactional Outbox: the event is written in the SAME database transaction as the
 * state change, then relayed to RabbitMQ by {@code OutboxRelay}. If RabbitMQ is down,
 * no event is lost - it simply stays unpublished until the broker is back.
 */
@Entity
@Table(name = "outbox_events", indexes = @Index(name = "idx_outbox_published", columnList = "published"))
@Getter
@Setter
@NoArgsConstructor
public class OutboxEvent {

    @Id
    private String eventId;

    @Column(nullable = false)
    private String routingKey;

    @Column(nullable = false, columnDefinition = "text")
    private String payload;

    @Column(nullable = false)
    private boolean published;

    private Instant createdAt;
    private Instant publishedAt;

    public OutboxEvent(String eventId, String routingKey, String payload) {
        this.eventId = eventId;
        this.routingKey = routingKey;
        this.payload = payload;
        this.published = false;
        this.createdAt = Instant.now();
    }
}
