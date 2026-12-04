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

@RestController
@RequiredArgsConstructor
public class ApprovalController {

    public record Decision(@NotBlank String approver, String comment) {
    }

    private final ApprovalService service;
    private final HealthEndpoint healthEndpoint;

    @GetMapping("/approvals")
    public List<ApprovalTask> list(@RequestParam(required = false) ApprovalTask.Status status) {
        return service.list(status);
    }

    @PostMapping("/approvals/{taskId}/approve")
    public ApprovalTask approve(@PathVariable Long taskId, @Valid @RequestBody Decision d) {
        return service.decide(taskId, true, d.approver(), d.comment());
    }

    @PostMapping("/approvals/{taskId}/reject")
    public ApprovalTask reject(@PathVariable Long taskId, @Valid @RequestBody Decision d) {
        return service.decide(taskId, false, d.approver(), d.comment());
    }

    @GetMapping("/health")
    public ResponseEntity<HealthComponent> health() {
        HealthComponent h = healthEndpoint.health();
        return ResponseEntity.status(Status.UP.equals(h.getStatus()) ? 200 : 503).body(h);
    }
}
