package com.bank.transfer.service;

import com.bank.transfer.domain.Account;
import com.bank.transfer.domain.TransferLog;
import com.bank.transfer.repository.AccountRepository;
import com.bank.transfer.repository.TransferLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TransferService {

    private final AccountRepository accountRepository;
    private final TransferLogRepository transferLogRepository;
    private final TransferLogService transferLogService;

    /**
     * [전략 1] 락 없음 - Race Condition 발생 시나리오
     * 여러 스레드가 동시에 접근하면 Lost Update 문제가 발생하여 잔액이 부정확해짐.
     */
    @Transactional
    public void transferWithNoLock(Long fromId, Long toId, Long amount) {
        Account fromAccount = accountRepository.findById(fromId)
                .orElseThrow(() -> new IllegalArgumentException("출금 계좌 없음"));
        Account toAccount = accountRepository.findById(toId)
                .orElseThrow(() -> new IllegalArgumentException("입금 계좌 없음"));

        fromAccount.withdraw(amount);
        toAccount.deposit(amount);
    }

    /**
     * [전략 2] 낙관적 락 (Optimistic Lock)
     * 충돌 시 ObjectOptimisticLockingFailureException 발생.
     * 반드시 OptimisticLockTransferFacade의 재시도 로직과 함께 사용해야 함.
     */
    @Transactional
    public void transferWithOptimisticLock(Long fromId, Long toId, Long amount) {
        Account fromAccount = accountRepository.findByIdWithOptimisticLock(fromId)
                .orElseThrow(() -> new IllegalArgumentException("출금 계좌 없음"));
        Account toAccount = accountRepository.findByIdWithOptimisticLock(toId)
                .orElseThrow(() -> new IllegalArgumentException("입금 계좌 없음"));

        fromAccount.withdraw(amount);
        toAccount.deposit(amount);
    }

    /**
     * [전략 3] 비관적 락 (Pessimistic Lock)
     * DB 레벨 SELECT FOR UPDATE로 행(Row)을 점유.
     * 단일 서버 환경에서 가장 확실한 정합성 보장.
     */
    @Transactional
    public void transferWithPessimisticLock(Long fromId, Long toId, Long amount) {
        Account fromAccount = accountRepository.findByIdWithPessimisticLock(fromId)
                .orElseThrow(() -> new IllegalArgumentException("출금 계좌 없음"));
        Account toAccount = accountRepository.findByIdWithPessimisticLock(toId)
                .orElseThrow(() -> new IllegalArgumentException("입금 계좌 없음"));

        fromAccount.withdraw(amount);
        toAccount.deposit(amount);
    }

    /**
     * [전략 4] Redis 분산 락 (Redisson) - 장애 복구 로직 포함
     * 분산 환경을 고려한 전역 락. RedissonCallTransferFacade에서 락 획득 후 호출.
     * Transactional Outbox Pattern 적용: PENDING 로그를 먼저 기록하고 이체 진행.
     */
    @Transactional
    public void transferWithRedissonLock(Long fromId, Long toId, Long amount) {
        Account fromAccount = accountRepository.findById(fromId).orElseThrow();

        TransferLog log = transferLogRepository.save(
                new TransferLog(fromId, toId, amount, fromAccount.getBalance())
        );

        try {
            Account toAccount = accountRepository.findById(toId).orElseThrow();
            fromAccount.withdraw(amount);
            toAccount.deposit(amount);
            log.complete();
        } catch (Exception e) {
            log.fail();
            throw e;
        }
    }

    /**
     * [장애 시뮬레이션] 출금 완료 후 입금 직전 서버 다운 시나리오
     * amount == 9999 일 때 RuntimeException 강제 발생.
     * REQUIRES_NEW 트랜잭션으로 저장된 TransferLog는 롤백되지 않고 PENDING 상태로 남음.
     */
    @Transactional
    public void transferWithForcedCrash(Long fromId, Long toId, Long amount) {
        Account fromAccount = accountRepository.findById(fromId).orElseThrow();
        Account toAccount = accountRepository.findById(toId).orElseThrow();

        TransferLog log = transferLogService.saveWithNewTransaction(
                fromId, toId, amount, fromAccount.getBalance()
        );

        fromAccount.withdraw(amount);
        accountRepository.saveAndFlush(fromAccount);

        if (amount == 9999L) {
            throw new RuntimeException("입금 직전 서버 강제 다운 시뮬레이션");
        }

        toAccount.deposit(amount);
        log.complete();
    }
}