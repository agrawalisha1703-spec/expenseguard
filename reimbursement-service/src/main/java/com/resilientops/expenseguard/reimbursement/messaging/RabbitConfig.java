package com.resilientops.expenseguard.reimbursement.messaging;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String EXCHANGE = "expenseguard.events";
    public static final String QUEUE = "reimbursement.approval-decided";

    @Bean
    TopicExchange eventsExchange() {
        return ExchangeBuilder.topicExchange(EXCHANGE).durable(true).build();
    }

    @Bean
    Queue decidedQueue() {
        return QueueBuilder.durable(QUEUE).deadLetterExchange("").deadLetterRoutingKey(QUEUE + ".dlq").build();
    }

    @Bean
    Queue decidedDlq() {
        return QueueBuilder.durable(QUEUE + ".dlq").build();
    }

    @Bean
    Binding approvalDecided(Queue decidedQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(decidedQueue).to(eventsExchange).with("approval.decided");
    }
}
