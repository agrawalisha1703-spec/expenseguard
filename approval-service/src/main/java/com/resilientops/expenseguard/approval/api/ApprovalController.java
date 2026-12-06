package com.resilientops.expenseguard.approval.api;

import com.resilientops.expenseguard.approval.domain.ApprovalTask;
import com.resilientops.expenseguard.approval.service.ApprovalService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.actuate.health.HealthComponent;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

// APPROVAL SERVICE — HTTP API (entry point for manager's actions)
// Exposes 3 endpoints:
//   GET  /approvals          → list all approval tasks (or filter by status)
//   POST /approvals/{id}/approve  → manager approves a task
//   POST /approvals/{id}/reject   → manager rejects a task
// All routing happens through NGINX: /approvals/** → approval-service:8083
@RestController
@RequiredArgsConstructor
public class ApprovalController {

    // Request body for approve/reject — must include approver name
    public record Decision(@NotBlank String approver, String comment) {
    }

    private final ApprovalService service;
    private final HealthEndpoint healthEndpoint;

    // Returns list of all approval tasks. Optional filter: ?status=PENDING
    @GetMapping("/approvals")
    public List<ApprovalTask> list(@RequestParam(required = false) ApprovalTask.Status status) {
        return service.list(status);
    }

    // Manager approves task — sends "approval.decided" with decision=APPROVED to RabbitMQ
    @PostMapping("/approvals/{taskId}/approve")
    public ApprovalTask approve(@PathVariable Long taskId, @Valid @RequestBody Decision d) {
        return service.decide(taskId, true, d.approver(), d.comment());
    }

    // Manager rejects task — sends "approval.decided" with decision=REJECTED to RabbitMQ
    @PostMapping("/approvals/{taskId}/reject")
    public ApprovalTask reject(@PathVariable Long taskId, @Valid @RequestBody Decision d) {
        return service.decide(taskId, false, d.approver(), d.comment());
    }

    // Health check used by Kubernetes liveness and readiness probes
    @GetMapping("/health")
    public ResponseEntity<HealthComponent> health() {
        HealthComponent h = healthEndpoint.health();
        return ResponseEntity.status(Status.UP.equals(h.getStatus()) ? 200 : 503).body(h);
    }
}
