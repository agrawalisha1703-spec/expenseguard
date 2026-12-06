package com.resilientops.expenseguard.audit;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.actuate.health.HealthComponent;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

// POLICY AUDIT SERVICE — HTTP API (called by Expense Service via REST)
// This is the REST endpoint that PolicyAuditClient.java in Expense Service calls.
// Exposes 4 endpoints:
//   POST /audits        → audit one expense (called by Expense Service's circuit breaker)
//   GET  /audits/{id}   → get audit result for one expense
//   GET  /audits        → list all audit records
//   GET  /policies      → show current policy limits (category limits, max age, etc.)
@RestController
@RequiredArgsConstructor
public class AuditController {

    private final PolicyEngine engine;             // does the actual 5-rule policy check
    private final AuditRecordRepository repo;      // reads/saves audit records in MongoDB
    private final PolicyProperties policy;         // holds the config values (limits, currency etc.)
    private final HealthEndpoint healthEndpoint;

    // Main endpoint — Expense Service calls this when employee submits an expense
    // PolicyEngine checks all 5 rules and returns PASSED or FLAGGED
    @PostMapping("/audits")
    public Map<String, Object> audit(@Valid @RequestBody AuditRequest request) {
        AuditRecord r = engine.audit(request);
        return Map.of("result", r.getResult(), "violations", r.getViolations());
    }

    // Get the saved audit result for a specific expense by its ID
    @GetMapping("/audits/{expenseId}")
    public AuditRecord get(@PathVariable Long expenseId) {
        return repo.findByExpenseId(expenseId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No audit for expense " + expenseId));
    }

    // List all audit records. Optional filter: ?result=FLAGGED or ?result=PASSED
    @GetMapping("/audits")
    public List<AuditRecord> list(@RequestParam(required = false) String result) {
        return result == null ? repo.findAll() : repo.findByResult(result.toUpperCase());
    }

    // Shows all current policy rules — useful to demonstrate what limits are set
    @GetMapping("/policies")
    public PolicyProperties policies() {
        return policy;
    }

    // Health check used by Kubernetes liveness and readiness probes
    @GetMapping("/health")
    public ResponseEntity<HealthComponent> health() {
        HealthComponent h = healthEndpoint.health();
        return ResponseEntity.status(Status.UP.equals(h.getStatus()) ? 200 : 503).body(h);
    }
}
