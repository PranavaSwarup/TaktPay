package com.taktpay.wallet.account;

import com.taktpay.common.security.CurrentUser;
import com.taktpay.common.web.ApiException;
import com.taktpay.wallet.ledger.LedgerEntryRepository;
import com.taktpay.wallet.ledger.LedgerEntryView;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/wallet")
class AccountController {

    record WalletResponse(UUID accountId, String handle, long balancePaise) {}

    private final AccountRepository accounts;
    private final LedgerEntryRepository entries;

    AccountController(AccountRepository accounts, LedgerEntryRepository entries) {
        this.accounts = accounts;
        this.entries = entries;
    }

    @GetMapping
    WalletResponse myWallet(@AuthenticationPrincipal Jwt jwt) {
        Account account = myAccount(jwt);
        return new WalletResponse(account.getId(), account.getHandle(), account.getBalancePaise());
    }

    @GetMapping("/entries")
    List<LedgerEntryView> myEntries(@AuthenticationPrincipal Jwt jwt,
                                    @RequestParam(defaultValue = "20") int limit) {
        return entries.findLatest(myAccount(jwt).getId(), Math.clamp(limit, 1, 100));
    }

    private Account myAccount(Jwt jwt) {
        // The account opens a moment after registration, when the UserRegistered event arrives.
        return accounts.findByUserId(CurrentUser.from(jwt).id())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "WALLET_NOT_READY",
                        "Your wallet is still being opened. Try again in a moment."));
    }
}
