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

/**
 * Exactly-once payout, defence in depth:
 *  1. Redis SETNX idempotency key (fast path, rejects concurrent duplicates)
 *  2. processed_events table (idempotent consumer for redelivered messages)
 *  3. UNIQUE(expenseId) constraint in PostgreSQL (final guarantee)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PayoutService {

    private final PayoutRepository payouts;
    private final OutboxEventRepository outbox;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    @Value("${payout.bank-limit}")
    private BigDecimal bankLimit;

    @Value("${payout.idempotency-ttl-hours}")
    private long ttlHours;

    public record Result(Payout payout, boolean duplicate) {
    }

    @Transactional
    public Result pay(String idempotencyKey, Long expenseId, String employeeId, BigDecimal amount, String currency) {
        Optional<Payout> existing = payouts.findByExpenseId(expenseId);
        if (existing.isPresent()) {
            log.info("Duplicate payout request for expense {} (key {}) - returning original", expenseId, idempotencyKey);
            return new Result(existing.get(), true);
        }
        if (!acquireKey(idempotencyKey, expenseId)) {
            return new Result(payouts.findByExpenseId(expenseId).orElse(null), true);
        }

        Payout p = new Payout();
        p.setExpenseId(expenseId);
        p.setEmployeeId(employeeId);
        p.setAmount(amount);
        p.setCurrency(currency);

        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("eventId", UUID.randomUUID().toString());
        ev.put("occurredAt", Instant.now().toString());
        ev.put("expenseId", expenseId);
        ev.put("employeeId", employeeId);
        ev.put("amount", amount);

        if (amount.compareTo(bankLimit) > 0) {           // simulated bank rejection
            p.setStatus(Payout.Status.FAILED);
            p.setFailureReason("Bank rejected: amount exceeds payout limit " + bankLimit);
            ev.put("eventType", "reimbursement.failed");
            ev.put("reason", p.getFailureReason());
        } else {
            p.setStatus(Payout.Status.PAID);
            p.setBankReference("BANK-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
            ev.put("eventType", "reimbursement.completed");
            ev.put("bankReference", p.getBankReference());
        }
        payouts.save(p);
        writeOutbox(ev);
        log.info("Payout for expense {} -> {}", expenseId, p.getStatus());
        return new Result(p, false);
    }

    /** Redis SETNX; if Redis is unavailable we degrade to the DB unique constraint instead of failing. */
    private boolean acquireKey(String key, Long expenseId) {
        try {
            Boolean ok = redis.opsForValue().setIfAbsent("payout:idem:" + key, String.valueOf(expenseId),
                    Duration.ofHours(ttlHours));
            return Boolean.TRUE.equals(ok);
        } catch (Exception e) {
            log.warn("Redis unavailable, relying on DB unique constraint: {}", e.getMessage());
            return true;
        }
    }

    private void writeOutbox(Map<String, Object> ev) {
        try {
            outbox.save(new OutboxEvent((String) ev.get("eventId"), (String) ev.get("eventType"), mapper.writeValueAsString(ev)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public List<Payout> list(String employeeId) {
        return employeeId == null ? payouts.findAll() : payouts.findByEmployeeIdOrderByIdDesc(employeeId);
    }

    public Optional<Payout> byExpense(Long expenseId) {
        return payouts.findByExpenseId(expenseId);
    }
}
