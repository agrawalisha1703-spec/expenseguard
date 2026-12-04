package com.resilientops.expenseguard.expense;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ExpenseReportApplication {
    public static void main(String[] args) {
        SpringApplication.run(ExpenseReportApplication.class, args);
    }
}
