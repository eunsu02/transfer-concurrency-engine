package com.bank.transfer.service;

import com.bank.transfer.domain.TransferLog;
import com.bank.transfer.repository.TransferLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TransferLogService {

    private final TransferLogRepository transferLogRepository;

    /**
     * 독립 트랜잭션으로 로그를 저장.
     * 호출한 쪽의 트랜잭션이 롤백되어도 이 로그는 DB에 남아 복구 서비스의 기준이 됨.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public TransferLog saveWithNewTransaction(Long fromId, Long toId, Long amount, Long fromBalanceBefore) {
        return transferLogRepository.save(new TransferLog(fromId, toId, amount, fromBalanceBefore));
    }
}
