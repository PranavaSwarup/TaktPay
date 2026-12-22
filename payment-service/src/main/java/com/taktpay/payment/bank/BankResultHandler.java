package com.taktpay.payment.bank;

import com.taktpay.payment.topup.TopUpService;
import com.taktpay.payment.withdrawal.WithdrawalService;
import org.springframework.stereotype.Component;

/** One place for bank results, whether a webhook brought them or one of our own jobs asked for them. */
@Component
public class BankResultHandler {

    private final TopUpService topUps;
    private final WithdrawalService withdrawals;

    BankResultHandler(TopUpService topUps, WithdrawalService withdrawals) {
        this.topUps = topUps;
        this.withdrawals = withdrawals;
    }

    public void handle(BankOperation operation) {
        if (operation.status() == BankOperation.Status.PENDING) {
            return; // nothing decided yet
        }
        switch (operation.kind()) {
            case CHARGE -> topUps.applyBankResult(operation);
            case PAYOUT -> withdrawals.applyBankResult(operation);
        }
    }
}
