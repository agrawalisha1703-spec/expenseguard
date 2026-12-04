package com.resilientops.expenseguard.expense.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ExpenseReportRepository extends JpaRepository<ExpenseReport, Long> {
    List<ExpenseReport> findByEmployeeIdOrderByIdDesc(String employeeId);

    List<ExpenseReport> findTop20ByStatusOrderByIdAsc(ExpenseStatus status);
}
