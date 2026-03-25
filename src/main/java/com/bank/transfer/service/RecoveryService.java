package com.bank.transfer.service;

import com.bank.transfer.domain.Account;
import com.bank.transfer.domain.TransferLog;
import com.bank.transfer.repository.AccountRepository;
import com.bank.transfer.repository.TransferLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class RecoveryService {

    private final TransferLogRepository transferLogRepository;
    private final AccountRepository accountRepository;

    /**
     * PENDING 상태 로그를 스캔하여 미완료 이체를 복구.
     *
     * 복구 판단 기준:
     *   - 출금 전 잔액(fromBalanceBefore) - 이체 금액(amount) == 현재 잔액
     *   → 출금은 DB에 반영됐으나 입금 전 서버가 다운된 것 → 출금액 원복
     *
     *   - 위 조건을 만족하지 않으면 트랜잭션 롤백으로 출금도 취소된 상태
     *   → 잔액 변경 없이 로그만 FAILED 처리
     */
    @Transactional
    public void recover() {
        List<TransferLog> pendingLogs = transferLogRepository.findAllByStatus(TransferLog.TransferStatus.PENDING);

        for (TransferLog log : pendingLogs) {
            Account fromAccount = accountRepository.findById(log.getFromAccountId())
                    .orElseThrow(() -> new RuntimeException("출금 계좌를 찾을 수 없음: " + log.getFromAccountId()));

            long expectedBalanceAfterWithdraw = log.getFromBalanceBefore() - log.getAmount();
            boolean wasWithdrawnBeforeCrash = fromAccount.getBalance().equals(expectedBalanceAfterWithdraw);

            if (wasWithdrawnBeforeCrash) {
                fromAccount.deposit(log.getAmount());
                System.out.printf("[복구] 거래 ID %d - 출금 원복 완료 (잔액 %d원 복원)%n",
                        log.getId(), log.getAmount());
            } else {
                System.out.printf("[복구] 거래 ID %d - 이미 롤백된 상태, 잔액 변경 없음%n", log.getId());
            }

            log.fail();
        }
    }
}
