package com.resilientops.expenseguard.reimbursement.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resilientops.expenseguard.reimbursement.domain.ProcessedEvent;
import com.resilientops.expenseguard.reimbursement.domain.ProcessedEventRepository;
import com.resilientops.expenseguard.reimbursement.service.PayoutService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Slf4j
@Component
@RequiredArgsConstructor
public class ApprovalEventListener {

    private final ObjectMapper mapper;
    private final PayoutService payoutService;
    private final ProcessedEventRepository processed;

    @Transactional
    @RabbitListener(queues = RabbitConfig.QUEUE)
    public void onApprovalDecided(Message message) throws Exception {
        JsonNode e = mapper.readTree(message.getBody());
        String eventId = e.path("eventId").asText();
        if (processed.existsById(eventId)) {
            log.info("Duplicate event {} ignored (idempotent consumer)", eventId);
            return;
        }
        if ("APPROVED".equals(e.path("decision").asText())) {
            long expenseId = e.path("expenseId").asLong();
            payoutService.pay("expense-" + expenseId, expenseId, e.path("employeeId").asText(),
                    new BigDecimal(e.path("amount").asText()), e.path("currency").asText());
        }
        processed.save(new ProcessedEvent(eventId));
    }
}
