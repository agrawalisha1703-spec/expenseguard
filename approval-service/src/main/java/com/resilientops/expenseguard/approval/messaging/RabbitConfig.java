package com.resilientops.expenseguard.approval.messaging;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String EXCHANGE = "expenseguard.events";
    public static final String QUEUE = "approval.expense-audited";

    @Bean
    TopicExchange eventsExchange() {
        return ExchangeBuilder.topicExchange(EXCHANGE).durable(true).build();
    }

    @Bean
    Queue auditedQueue() {
        return QueueBuilder.durable(QUEUE).deadLetterExchange("").deadLetterRoutingKey(QUEUE + ".dlq").build();
    }

    @Bean
    Queue auditedDlq() {
        return QueueBuilder.durable(QUEUE + ".dlq").build();
    }

    @Bean
    Binding expenseAudited(Queue auditedQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(auditedQueue).to(eventsExchange).with("expense.audited");
    }

    /** Saga compensation: a failed reimbursement re-opens the approval task. */
    @Bean
    Binding reimbursementFailed(Queue auditedQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(auditedQueue).to(eventsExchange).with("reimbursement.failed");
    }
}
