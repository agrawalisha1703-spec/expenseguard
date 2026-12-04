package com.resilientops.expenseguard.approval.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resilientops.expenseguard.approval.domain.ProcessedEvent;
import com.resilientops.expenseguard.approval.domain.ProcessedEventRepository;
import com.resilientops.expenseguard.approval.service.ApprovalService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
public class ExpenseEventListener {

    private final ObjectMapper mapper;
    private final ApprovalService service;
    private final ProcessedEventRepository processed;

    @Transactional
    @RabbitListener(queues = RabbitConfig.QUEUE)
    public void onEvent(Message message) throws Exception {
        JsonNode e = mapper.readTree(message.getBody());
        String eventId = e.path("eventId").asText();
        if (processed.existsById(eventId)) {
            log.info("Duplicate event {} ignored (idempotent consumer)", eventId);
            return;
        }
        switch (e.path("eventType").asText()) {
            case "expense.audited" -> service.onExpenseAudited(e);
            case "reimbursement.failed" -> service.onReimbursementFailed(e);
            default -> log.debug("Ignoring {}", e.path("eventType").asText());
        }
        processed.save(new ProcessedEvent(eventId));
    }
}
