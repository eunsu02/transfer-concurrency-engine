package com.bank.transfer.service;

import lombok.RequiredArgsConstructor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OptimisticLockTransferFacade {

    private final TransferService transferService;

    /**
     * 낙관적 락 충돌 시 재시도(Retry with Backoff) 처리.
     * 충돌이 잦은 고경합 환경에서는 CPU 사용률이 급증할 수 있어
     * 비관적 락 또는 Redis 분산 락이 더 적합할 수 있음.
     */
    public void transfer(Long fromId, Long toId, Long amount) throws InterruptedException {
        while (true) {
            try {
                transferService.transferWithOptimisticLock(fromId, toId, amount);
                return;
            } catch (ObjectOptimisticLockingFailureException e) {
                Thread.sleep(50);
            }
        }
    }
}
