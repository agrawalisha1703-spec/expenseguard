package com.resilientops.expenseguard.reimbursement.api;

import com.resilientops.expenseguard.reimbursement.domain.Payout;
import com.resilientops.expenseguard.reimbursement.service.PayoutService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.actuate.health.HealthComponent;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequiredArgsConstructor
public class ReimbursementController {

    public record PayoutRequest(@NotNull Long expenseId, @NotBlank String employeeId,
                                @NotNull @DecimalMin("0.01") BigDecimal amount, @NotBlank String currency) {
    }

    private final PayoutService service;
    private final HealthEndpoint healthEndpoint;

    /** Manual payout API (idempotency demo): same Idempotency-Key twice -> one payout, 200 on the replay. */
    @PostMapping("/reimbursements")
    public ResponseEntity<Payout> pay(@RequestHeader("Idempotency-Key") String key, @Valid @RequestBody PayoutRequest r) {
        PayoutService.Result res = service.pay(key, r.expenseId(), r.employeeId(), r.amount(), r.currency());
        return ResponseEntity.status(res.duplicate() ? HttpStatus.OK : HttpStatus.CREATED)
                .header("Idempotent-Replay", String.valueOf(res.duplicate()))
                .body(res.payout());
    }

    @GetMapping("/reimbursements")
    public List<Payout> list(@RequestParam(required = false) String employeeId) {
        return service.list(employeeId);
    }

    @GetMapping("/reimbursements/{expenseId}")
    public ResponseEntity<Payout> byExpense(@PathVariable Long expenseId) {
        return ResponseEntity.of(service.byExpense(expenseId));
    }

    @GetMapping("/health")
    public ResponseEntity<HealthComponent> health() {
        HealthComponent h = healthEndpoint.health();
        return ResponseEntity.status(Status.UP.equals(h.getStatus()) ? 200 : 503).body(h);
    }
}
