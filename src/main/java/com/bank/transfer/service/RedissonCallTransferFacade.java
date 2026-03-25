package com.bank.transfer.service;

import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
public class RedissonCallTransferFacade {

    private final RedissonClient redissonClient;
    private final TransferService transferService;

    /**
     * Pub/Sub 기반 Redisson 분산 락으로 전역 동시성 제어.
     * Lettuce(Spin Lock) 대비 Redis 부하가 적고 다중 서버 환경에서도 안전하게 동작.
     */
    public void transfer(Long fromId, Long toId, Long amount) {
        String lockKey = "lock:transfer:" + fromId;
        RLock lock = redissonClient.getLock(lockKey);

        try {
            boolean acquired = lock.tryLock(10, 1, TimeUnit.SECONDS);
            if (!acquired) {
                throw new RuntimeException("락 획득 실패 - 요청이 너무 많습니다.");
            }
            transferService.transferWithRedissonLock(fromId, toId, amount);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("락 획득 중 인터럽트 발생", e);
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}
