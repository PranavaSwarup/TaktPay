package com.taktpay.payment.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class WithdrawalStateTest {

    private final Withdrawal withdrawal = new Withdrawal();

    WithdrawalStateTest() {
        ReflectionTestUtils.setField(withdrawal, "status", Withdrawal.Status.REQUESTED);
    }

    @Test
    void cannotPayOutBeforeTheMoneyIsHeld() {
        assertThatThrownBy(withdrawal::bankPaid).isInstanceOf(IllegalStateException.class);
        assertThat(withdrawal.getStatus()).isEqualTo(Withdrawal.Status.REQUESTED);
    }

    @Test
    void cannotGiveMoneyBackAfterTheBankPaid() {
        withdrawal.moneyHeld();
        withdrawal.bankPaid();
        assertThatThrownBy(() -> withdrawal.bankRefused("late")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(withdrawal::holdReleased).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aFinishedWithdrawalNeverChanges() {
        withdrawal.holdRefused("not enough money");
        assertThatThrownBy(withdrawal::moneyHeld).isInstanceOf(IllegalStateException.class);
    }
}
