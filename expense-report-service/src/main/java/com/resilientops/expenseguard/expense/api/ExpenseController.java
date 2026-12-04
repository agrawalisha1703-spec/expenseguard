package com.resilientops.expenseguard.expense.api;

import com.resilientops.expenseguard.expense.domain.ExpenseReport;
import com.resilientops.expenseguard.expense.service.ExpenseService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/expenses")
@RequiredArgsConstructor
public class ExpenseController {

    private final ExpenseService service;

    /** Returns 201 when audited, 202 Accepted when the audit is deferred (AUDIT_PENDING fallback). */
    @PostMapping
    public ResponseEntity<ExpenseReport> submit(@Valid @RequestBody CreateExpenseRequest request) {
        ExpenseReport r = service.submit(request);
        HttpStatus status = switch (r.getStatus()) {
            case AUDIT_PENDING -> HttpStatus.ACCEPTED;
            default -> HttpStatus.CREATED;
        };
        return ResponseEntity.status(status).body(r);
    }

    @GetMapping("/{id}")
    public ExpenseReport get(@PathVariable Long id) {
        return service.get(id);
    }

    @GetMapping
    public List<ExpenseReport> list(@RequestParam(required = false) String employeeId) {
        return service.list(employeeId);
    }
}
