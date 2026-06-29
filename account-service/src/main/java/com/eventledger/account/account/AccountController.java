package com.eventledger.account.account;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.HashMap;
import java.util.Map;

@RestController
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @PostMapping("/accounts/{accountId}/transactions")
    public ResponseEntity<AccountResponse> applyTransaction(
            @PathVariable("accountId") String accountId,
            @Valid @RequestBody TransactionRequest request) {
        Account account = accountService.applyTransaction(accountId, request);
        return ResponseEntity.ok(new AccountResponse(account));
    }

    @GetMapping("/accounts/{accountId}")
    public ResponseEntity<AccountResponse> getAccountDetails(@PathVariable("accountId") String accountId) {
        Account account = accountService.getAccountDetails(accountId);
        return ResponseEntity.ok(new AccountResponse(account));
    }

    @GetMapping("/accounts/{accountId}/balance")
    public ResponseEntity<AccountBalanceResponse> getAccountBalance(@PathVariable("accountId") String accountId) {
        AccountBalanceResponse balanceResponse = accountService.getAccountBalance(accountId);
        return ResponseEntity.ok(balanceResponse);
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> healthCheck() {
        Map<String, String> status = new HashMap<>();
        status.put("status", "UP");
        status.put("service", "account-service");
        return ResponseEntity.ok(status);
    }
}
