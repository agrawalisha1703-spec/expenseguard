package com.resilientops.expenseguard.expense.messaging;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String EXCHANGE = "expenseguard.events";
    public static final String QUEUE = "expense-report.status-updates";

    @Bean
    TopicExchange eventsExchange() {
        return ExchangeBuilder.topicExchange(EXCHANGE).durable(true).build();
    }

    @Bean
    Queue statusQueue() {
        return QueueBuilder.durable(QUEUE).deadLetterExchange("").deadLetterRoutingKey(QUEUE + ".dlq").build();
    }

    @Bean
    Queue statusDlq() {
        return QueueBuilder.durable(QUEUE + ".dlq").build();
    }

    @Bean
    Binding approvalDecided(Queue statusQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(statusQueue).to(eventsExchange).with("approval.decided");
    }

    @Bean
    Binding reimbursementEvents(Queue statusQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(statusQueue).to(eventsExchange).with("reimbursement.*");
    }
}
