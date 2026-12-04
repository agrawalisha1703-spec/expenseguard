package com.resilientops.expenseguard.reimbursement.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PayoutRepository extends JpaRepository<Payout, Long> {
    Optional<Payout> findByExpenseId(Long expenseId);

    List<Payout> findByEmployeeIdOrderByIdDesc(String employeeId);
}
