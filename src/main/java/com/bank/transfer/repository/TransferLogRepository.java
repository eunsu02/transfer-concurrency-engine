package com.bank.transfer.repository;

import com.bank.transfer.domain.TransferLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TransferLogRepository extends JpaRepository<TransferLog, Long> {

    List<TransferLog> findAllByStatus(TransferLog.TransferStatus status);
}
