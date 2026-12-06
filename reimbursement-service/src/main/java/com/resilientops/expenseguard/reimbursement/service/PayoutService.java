package com.resilientops.expenseguard.reimbursement.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resilientops.expenseguard.reimbursement.domain.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

// THE FINANCE TEAM — pays the employee and guarantees it's never paid twice
// 3 layers of protection against duplicate payments:
//   Layer 1: Redis SETNX (fastest — rejects concurrent duplicates immediately)
//   Layer 2: Check DB for existing payout
//   Layer 3: PostgreSQL UNIQUE constraint on expenseId (final safety net)
@Slf4j
@Service
@RequiredArgsConstructor
public class PayoutService {

    // talks to payouts table in PostgreSQL
    private final PayoutRepository payouts;
    // stores outgoing RabbitMQ messages in DB (Outbox Pattern)
    private final OutboxEventRepository outbox;
    // Redis client — used for fast duplicate checking
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    // maximum bank payout limit — from ConfigMap (₹100,000)
    // amounts above this are rejected by the simulated bank
    @Value("${payout.bank-limit}")
    private BigDecimal bankLimit;

    // how long to keep the idempotency key in Redis (in hours)
    @Value("${payout.idempotency-ttl-hours}")
    private long ttlHours;

    // Result record — returns the payout and whether it was a duplicate
    public record Result(Payout payout, boolean duplicate) {}

    // Main method — called when "approval.decided" message arrives from Approval Service
    @Transactional
    public Result pay(String idempotencyKey, Long expenseId, String employeeId, BigDecimal amount, String currency) {

        // LAYER 2: Check database — if payout already exists for this expense, return it
        Optional<Payout> existing = payouts.findByExpenseId(expenseId);
        if (existing.isPresent()) {
            log.info("Duplicate payout request for expense {} (key {}) - returning original", expenseId, idempotencyKey);
            return new Result(existing.get(), true); // already paid — don't pay again
        }

        // LAYER 1: Try to acquire Redis lock — if key already exists, another request is processing it
        if (!acquireKey(idempotencyKey, expenseId)) {
            return new Result(payouts.findByExpenseId(expenseId).orElse(null), true); // concurrent duplicate
        }

        // Create the payout record
        Payout p = new Payout();
        p.setExpenseId(expenseId);
        p.setEmployeeId(employeeId);
        p.setAmount(amount);
        p.setCurrency(currency);

        // Build the RabbitMQ message to send back
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("eventId", UUID.randomUUID().toString());
        ev.put("occurredAt", Instant.now().toString());
        ev.put("expenseId", expenseId);
        ev.put("employeeId", employeeId);
        ev.put("amount", amount);

        // Simulated bank check: if amount exceeds bank limit → payment fails
        if (amount.compareTo(bankLimit) > 0) {
            p.setStatus(Payout.Status.FAILED);
            p.setFailureReason("Bank rejected: amount exceeds payout limit " + bankLimit);
            ev.put("eventType", "reimbursement.failed"); // triggers saga compensation in Approval Service
            ev.put("reason", p.getFailureReason());
        } else {
            // Payment successful — generate a fake bank reference number
            p.setStatus(Payout.Status.PAID);
            p.setBankReference("BANK-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
            ev.put("eventType", "reimbursement.completed"); // tells Expense Service to mark as REIMBURSED
            ev.put("bankReference", p.getBankReference());
        }

        // LAYER 3: Save to DB — PostgreSQL UNIQUE(expenseId) constraint prevents any duplicate at DB level
        payouts.save(p);
        writeOutbox(ev); // save message to outbox — OutboxRelay will send to RabbitMQ
        log.info("Payout for expense {} -> {}", expenseId, p.getStatus());
        return new Result(p, false);
    }

    // LAYER 1: Redis SETNX — sets key only if it doesn't exist (atomic operation)
    // Returns true if lock acquired (proceed with payment)
    // Returns false if key already exists (duplicate request — skip)
    // If Redis is down — fall through to DB unique constraint (layer 3) instead of failing
    private boolean acquireKey(String key, Long expenseId) {
        try {
            Boolean ok = redis.opsForValue().setIfAbsent("payout:idem:" + key, String.valueOf(expenseId),
                    Duration.ofHours(ttlHours)); // key expires after ttlHours
            return Boolean.TRUE.equals(ok);
        } catch (Exception e) {
            // Redis is unavailable — log warning and rely on DB unique constraint instead
            log.warn("Redis unavailable, relying on DB unique constraint: {}", e.getMessage());
            return true; // proceed — PostgreSQL UNIQUE constraint will catch any duplicate
        }
    }

    // Saves the RabbitMQ message to outbox_events table
    private void writeOutbox(Map<String, Object> ev) {
        try {
            outbox.save(new OutboxEvent((String) ev.get("eventId"), (String) ev.get("eventType"), mapper.writeValueAsString(ev)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    // Returns all payouts — used by GET /reimbursements
    public List<Payout> list(String employeeId) {
        return employeeId == null ? payouts.findAll() : payouts.findByEmployeeIdOrderByIdDesc(employeeId);
    }

    public Optional<Payout> byExpense(Long expenseId) {
        return payouts.findByExpenseId(expenseId);
    }
}
