package com.resilientops.expenseguard.expense.audit;

import com.resilientops.expenseguard.expense.domain.ExpenseReport;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

// THE PHONE — makes the REST call from Expense Service to Policy Audit Service
// THIS IS WHERE THE CIRCUIT BREAKER LIVES
// If Audit Service is down or slow, the circuit breaker stops calling it and uses fallback instead
@Slf4j
@Component
public class PolicyAuditClient {

    // the HTTP client used to make REST calls to Audit Service
    private final RestClient restClient;

    // Constructor — reads the Audit Service URL and timeout values from application.yml
    public PolicyAuditClient(@Value("${policy-audit.url}") String baseUrl,
                             @Value("${policy-audit.connect-timeout-ms}") int connectTimeout,
                             @Value("${policy-audit.read-timeout-ms}") int readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout); // how long to wait while connecting
        factory.setReadTimeout(readTimeout);        // how long to wait for a response (2 seconds max)
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    // @CircuitBreaker — monitors the calls to Audit Service. When 50% of calls fail, it stops calling and runs the fallback method instead.
    // name = "policyAudit" — matches the config in application.yml
    // fallbackMethod = "auditFallback" — if circuit is OPEN or call fails, run this method instead
    
    @CircuitBreaker(name = "policyAudit", fallbackMethod = "auditFallback")
    public AuditResult audit(ExpenseReport report) {
        // Build the request body with expense details
        Map<String, Object> body = Map.of(
                "expenseId", report.getId(),
                "employeeId", report.getEmployeeId(),
                "category", report.getCategory(),
                "amount", report.getAmount(),
                "currency", report.getCurrency(),
                "receiptId", report.getReceiptId(),
                "expenseDate", report.getExpenseDate().toString());
        // Make the POST /audits REST call to Policy Audit Service and return the result
        return restClient.post().uri("/audits").body(body).retrieve().body(AuditResult.class);
    }

    // FALLBACK METHOD — called when Audit Service is down OR circuit breaker is OPEN
    // Instead of returning an error, we return AUDIT_PENDING — claim is saved and retried later
    // This is graceful degradation — the system keeps working even when a dependency fails
    //The fallback method returns AUDIT_PENDING so the employee never sees an error. The expense is saved and retried automatically every 15 seconds.
    
    @SuppressWarnings("unused")
    private AuditResult auditFallback(ExpenseReport report, Throwable t) {
        log.warn("Policy Audit unavailable for expense {} -> fallback AUDIT_PENDING ({}: {})",
                report.getId(), t.getClass().getSimpleName(), t.getMessage());
        // Return AUDIT_PENDING — employee gets success response, claim retried in background
        return AuditResult.pending("Policy Audit Service unavailable - audit will be retried automatically");
    }
}
