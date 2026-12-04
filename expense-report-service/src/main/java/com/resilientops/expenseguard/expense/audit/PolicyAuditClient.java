package com.resilientops.expenseguard.expense.audit;

import com.resilientops.expenseguard.expense.domain.ExpenseReport;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Synchronous REST call Expense Report -> Policy Audit, protected by a Resilience4j circuit breaker.
 * The service is located by its DNS name (Docker Compose / Kubernetes Service), not by IP.
 */
@Slf4j
@Component
public class PolicyAuditClient {

    private final RestClient restClient;

    public PolicyAuditClient(@Value("${policy-audit.url}") String baseUrl,
                             @Value("${policy-audit.connect-timeout-ms}") int connectTimeout,
                             @Value("${policy-audit.read-timeout-ms}") int readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);   // hard timeout: a hung dependency cannot block us
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @CircuitBreaker(name = "policyAudit", fallbackMethod = "auditFallback")
    public AuditResult audit(ExpenseReport report) {
        Map<String, Object> body = Map.of(
                "expenseId", report.getId(),
                "employeeId", report.getEmployeeId(),
                "category", report.getCategory(),
                "amount", report.getAmount(),
                "currency", report.getCurrency(),
                "receiptId", report.getReceiptId(),
                "expenseDate", report.getExpenseDate().toString());
        return restClient.post().uri("/audits").body(body).retrieve().body(AuditResult.class);
    }

    /** Fallback: graceful degradation - accept the report, audit later. Covers errors AND an OPEN breaker. */
    @SuppressWarnings("unused")
    private AuditResult auditFallback(ExpenseReport report, Throwable t) {
        log.warn("Policy Audit unavailable for expense {} -> fallback AUDIT_PENDING ({}: {})",
                report.getId(), t.getClass().getSimpleName(), t.getMessage());
        return AuditResult.pending("Policy Audit Service unavailable - audit will be retried automatically");
    }
}
