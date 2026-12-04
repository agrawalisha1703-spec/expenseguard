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

@RestController
@RequiredArgsConstructor
public class AuditController {

    private final PolicyEngine engine;
    private final AuditRecordRepository repo;
    private final PolicyProperties policy;
    private final HealthEndpoint healthEndpoint;

    @PostMapping("/audits")
    public Map<String, Object> audit(@Valid @RequestBody AuditRequest request) {
        AuditRecord r = engine.audit(request);
        return Map.of("result", r.getResult(), "violations", r.getViolations());
    }

    @GetMapping("/audits/{expenseId}")
    public AuditRecord get(@PathVariable Long expenseId) {
        return repo.findByExpenseId(expenseId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No audit for expense " + expenseId));
    }

    @GetMapping("/audits")
    public List<AuditRecord> list(@RequestParam(required = false) String result) {
        return result == null ? repo.findAll() : repo.findByResult(result.toUpperCase());
    }

    @GetMapping("/policies")
    public PolicyProperties policies() {
        return policy;
    }

    @GetMapping("/health")
    public ResponseEntity<HealthComponent> health() {
        HealthComponent h = healthEndpoint.health();
        return ResponseEntity.status(Status.UP.equals(h.getStatus()) ? 200 : 503).body(h);
    }
}
