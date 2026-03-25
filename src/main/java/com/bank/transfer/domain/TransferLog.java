package com.bank.transfer.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Getter
@NoArgsConstructor
public class TransferLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long fromAccountId;
    private Long toAccountId;
    private Long amount;
    private Long fromBalanceBefore;

    @Enumerated(EnumType.STRING)
    private TransferStatus status;

    public TransferLog(Long fromAccountId, Long toAccountId, Long amount, Long fromBalanceBefore) {
        this.fromAccountId = fromAccountId;
        this.toAccountId = toAccountId;
        this.amount = amount;
        this.fromBalanceBefore = fromBalanceBefore;
        this.status = TransferStatus.PENDING;
    }

    public void complete() {
        this.status = TransferStatus.SUCCESS;
    }

    public void fail() {
        this.status = TransferStatus.FAILED;
    }

    public enum TransferStatus {
        PENDING, SUCCESS, FAILED
    }
}
