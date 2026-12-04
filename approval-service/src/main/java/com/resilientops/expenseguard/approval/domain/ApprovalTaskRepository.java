package com.resilientops.expenseguard.approval.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ApprovalTaskRepository extends JpaRepository<ApprovalTask, Long> {
    Optional<ApprovalTask> findByExpenseId(Long expenseId);

    List<ApprovalTask> findByStatusOrderByIdAsc(ApprovalTask.Status status);
}
