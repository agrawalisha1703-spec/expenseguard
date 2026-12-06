package com.resilientops.expenseguard.expense.api;

import com.resilientops.expenseguard.expense.domain.ExpenseReport;
import com.resilientops.expenseguard.expense.service.ExpenseService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

// THE DOOR of Expense Service — receives all HTTP requests from outside (via NGINX Gateway)
@RestController // tells Spring: this class handles HTTP requests and returns JSON
@RequestMapping("/expenses") // all requests starting with /expenses come here
@RequiredArgsConstructor // automatically creates constructor with all required fields
public class ExpenseController {

    // the brain — all logic is in ExpenseService, controller just delegates to it
    private final ExpenseService service;

    // POST /expenses — employee submits a new expense claim
    // Returns 201 (created) if audited immediately, or 202 (accepted) if audit is pending
    @PostMapping
    public ResponseEntity<ExpenseReport> submit(@Valid @RequestBody CreateExpenseRequest request) {
        ExpenseReport r = service.submit(request); // hand off to the brain
        HttpStatus status = switch (r.getStatus()) {
            case AUDIT_PENDING -> HttpStatus.ACCEPTED; // 202 — saved but audit pending
            default -> HttpStatus.CREATED;             // 201 — fully processed
        };
        return ResponseEntity.status(status).body(r); // send response back to client
    }

    // GET /expenses/{id} — fetch one expense by its ID
    @GetMapping("/{id}")
    public ExpenseReport get(@PathVariable Long id) {
        return service.get(id);
    }

    // GET /expenses — fetch all expenses (or filter by employeeId if provided)
    @GetMapping
    public List<ExpenseReport> list(@RequestParam(required = false) String employeeId) {
        return service.list(employeeId);
    }
}
