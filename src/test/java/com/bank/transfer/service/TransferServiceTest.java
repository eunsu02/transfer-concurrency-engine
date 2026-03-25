package com.bank.transfer.service;

import com.bank.transfer.domain.Account;
import com.bank.transfer.domain.TransferLog;
import com.bank.transfer.repository.AccountRepository;
import com.bank.transfer.repository.TransferLogRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
class TransferServiceTest {

    private static final int THREAD_COUNT = 100;
    private static final long INITIAL_BALANCE = 100_000L;
    private static final long TRANSFER_AMOUNT = 1_000L;

    @Autowired TransferService transferService;
    @Autowired OptimisticLockTransferFacade optimisticLockFacade;
    @Autowired RedissonCallTransferFacade redissonFacade;
    @Autowired RecoveryService recoveryService;
    @Autowired AccountRepository accountRepository;
    @Autowired TransferLogRepository transferLogRepository;
    @Autowired EntityManager entityManager;

    @BeforeEach
    void setUp() {
        transferLogRepository.deleteAllInBatch();
        accountRepository.deleteAllInBatch();
//        entityManager.flush();
//        entityManager.clear();
    }

    // =========================================================
    // 동시성 제어 전략 비교
    // =========================================================

    @Nested
    @DisplayName("동시성 제어 전략 비교")
    class ConcurrencyStrategyTest {

        @Test
        @DisplayName("[전략 1] 락 없음 - Race Condition으로 잔액 불일치 발생")
        void noLock_shouldCauseRaceCondition() throws InterruptedException {
            Account accountA = accountRepository.save(new Account("A-NOLOCK", INITIAL_BALANCE));
            Account accountB = accountRepository.save(new Account("B-NOLOCK", 0L));

            runConcurrently(() ->
                    transferService.transferWithNoLock(accountA.getId(), accountB.getId(), TRANSFER_AMOUNT)
            );

            Account finalA = accountRepository.findById(accountA.getId()).orElseThrow();
            System.out.printf("[락 없음] 최종 잔액: %,d원 (기대: 0원)%n", finalA.getBalance());

            // 의도적으로 실패를 보여주는 테스트이므로 단순 출력만 확인
            // assertThat(finalA.getBalance()).isEqualTo(0L); // 주석 해제 시 Race Condition으로 실패
        }

        @Test
        @DisplayName("[전략 2] 낙관적 락 + 재시도 - 충돌 시 Retry로 최종 정합성 보장")
        void optimisticLock_withRetry_shouldEnsureConsistency() throws InterruptedException {
            Account accountA = accountRepository.save(new Account("A-OPTIMISTIC", INITIAL_BALANCE));
            Account accountB = accountRepository.save(new Account("B-OPTIMISTIC", 0L));

            runConcurrently(() -> {
                try {
                    optimisticLockFacade.transfer(accountA.getId(), accountB.getId(), TRANSFER_AMOUNT);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });

            Account finalA = accountRepository.findById(accountA.getId()).orElseThrow();
            System.out.printf("[낙관적 락] 최종 잔액: %,d원%n", finalA.getBalance());

            assertThat(finalA.getBalance()).isEqualTo(0L);
        }

        @Test
        @DisplayName("[전략 3] 비관적 락 - SELECT FOR UPDATE로 단일 서버 정합성 보장")
        void pessimisticLock_shouldEnsureConsistency() throws InterruptedException {
            Account accountA = accountRepository.save(new Account("A-PESSIMISTIC", INITIAL_BALANCE));
            Account accountB = accountRepository.save(new Account("B-PESSIMISTIC", 0L));

            runConcurrently(() ->
                    transferService.transferWithPessimisticLock(accountA.getId(), accountB.getId(), TRANSFER_AMOUNT)
            );

            Account finalA = accountRepository.findById(accountA.getId()).orElseThrow();
            System.out.printf("[비관적 락] 최종 잔액: %,d원%n", finalA.getBalance());

            assertThat(finalA.getBalance()).isEqualTo(0L);
        }

        @Test
        @DisplayName("[전략 4] Redis 분산 락 (Redisson) - 다중 서버 환경 정합성 보장")
        void redissonLock_shouldEnsureConsistency() throws InterruptedException {
            Account accountA = accountRepository.save(new Account("A-REDISSON", INITIAL_BALANCE));
            Account accountB = accountRepository.save(new Account("B-REDISSON", 0L));

            runConcurrently(() ->
                    redissonFacade.transfer(accountA.getId(), accountB.getId(), TRANSFER_AMOUNT)
            );

            Account finalA = accountRepository.findById(accountA.getId()).orElseThrow();
            System.out.printf("[Redisson 락] 최종 잔액: %,d원%n", finalA.getBalance());

            assertThat(finalA.getBalance()).isEqualTo(0L);
        }
    }

    // =========================================================
    // 장애 복구 (Transactional Outbox Pattern)
    // =========================================================

    @Nested
    @DisplayName("Transactional Outbox Pattern - 장애 복구")
    class OutboxPatternTest {

        @Test
        @DisplayName("출금 완료 후 입금 직전 서버 다운 → PENDING 로그 생성 확인")
        void forcedCrash_shouldLeavePendingLog() {
            Account accountA = accountRepository.saveAndFlush(new Account("A-CRASH", 10_000L));
            Account accountB = accountRepository.saveAndFlush(new Account("B-CRASH", 0L));

            assertThrows(RuntimeException.class, () ->
                    transferService.transferWithForcedCrash(accountA.getId(), accountB.getId(), 9999L)
            );

            List<TransferLog> pendingLogs = transferLogRepository.findAllByStatus(TransferLog.TransferStatus.PENDING);
            assertThat(pendingLogs).hasSize(1);
            System.out.println("[장애 시뮬레이션] PENDING 로그 생성 확인: " + pendingLogs.get(0).getStatus());
        }

        @Test
        @DisplayName("복구 서비스 실행 → 출금 원복 및 최종 잔액 복원 확인")
        void recover_shouldRestoreBalanceWhenWithdrawWasCommitted() {
            Account accountA = accountRepository.saveAndFlush(new Account("A-RECOVER", 10_000L));
            Account accountB = accountRepository.saveAndFlush(new Account("B-RECOVER", 0L));

            // 장애 발생
            try {
                transferService.transferWithForcedCrash(accountA.getId(), accountB.getId(), 9999L);
            } catch (RuntimeException ignored) { }

            // JPA 1차 캐시 제거 후 실제 DB 상태(1원) 기준으로 복구
            entityManager.clear();

            recoveryService.recover();
            entityManager.clear();

            Account recoveredA = accountRepository.findById(accountA.getId()).orElseThrow();
            System.out.printf("[복구 완료] 최종 잔액: %,d원%n", recoveredA.getBalance());

            assertThat(recoveredA.getBalance()).isEqualTo(10_000L);
        }
    }

    // =========================================================
    // 공통 유틸
    // =========================================================

    private void runConcurrently(Runnable task) throws InterruptedException {
        ExecutorService executor = Executors.newFixedThreadPool(32);
        CountDownLatch latch = new CountDownLatch(THREAD_COUNT);

        for (int i = 0; i < THREAD_COUNT; i++) {
            executor.submit(() -> {
                try {
                    task.run();
                } finally {
                    latch.countDown();
                }
            });
        }

        latch.await();
        executor.shutdown();
    }
}