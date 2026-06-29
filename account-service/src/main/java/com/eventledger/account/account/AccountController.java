package com.eventledger.account.account;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.HashMap;
import java.util.Map;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@Tag(name = "Accounts", description = "Endpoints for applying transactions and querying balance details")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @PostMapping("/accounts/{accountId}/transactions")
    @Operation(summary = "Apply a transaction", description = "Applies a debit or credit transaction to an account balance, enforcing transaction idempotency.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Transaction applied successfully (or was skipped as a duplicate)"),
            @ApiResponse(responseCode = "400", description = "Invalid validation constraints or inputs")
    })
    public ResponseEntity<AccountResponse> applyTransaction(
            @PathVariable("accountId") String accountId,
            @Valid @RequestBody TransactionRequest request) {
        Account account = accountService.applyTransaction(accountId, request);
        return ResponseEntity.ok(new AccountResponse(account));
    }

    @GetMapping("/accounts/{accountId}")
    @Operation(summary = "Get account details", description = "Retrieves current balance and recent transactions for an account.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Account details loaded successfully")
    })
    public ResponseEntity<AccountResponse> getAccountDetails(@PathVariable("accountId") String accountId) {
        Account account = accountService.getAccountDetails(accountId);
        return ResponseEntity.ok(new AccountResponse(account));
    }

    @GetMapping("/accounts/{accountId}/balance")
    @Operation(summary = "Get account balance", description = "Retrieves only the current net balance for an account.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Balance loaded successfully")
    })
    public ResponseEntity<AccountBalanceResponse> getAccountBalance(@PathVariable("accountId") String accountId) {
        AccountBalanceResponse balanceResponse = accountService.getAccountBalance(accountId);
        return ResponseEntity.ok(balanceResponse);
    }

    @GetMapping("/health")
    @Operation(summary = "Health check", description = "Returns the status and service information.")
    public ResponseEntity<Map<String, String>> healthCheck() {
        Map<String, String> status = new HashMap<>();
        status.put("status", "UP");
        status.put("service", "account-service");
        return ResponseEntity.ok(status);
    }
}
