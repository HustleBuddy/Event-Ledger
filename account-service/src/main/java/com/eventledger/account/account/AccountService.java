package com.eventledger.account.account;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;

@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;

    public AccountService(AccountRepository accountRepository, TransactionRepository transactionRepository) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
    }

    @Transactional
    public Account applyTransaction(String accountId, TransactionRequest request) {
        // Idempotency check: check if eventId has already been processed
        if (transactionRepository.existsByEventId(request.getEventId())) {
            log.info("Transaction for eventId {} has already been applied. Skipping.", request.getEventId());
            return accountRepository.findById(accountId)
                    .orElseThrow(() -> new AccountNotFoundException("Account not found: " + accountId));
        }

        log.info("Applying transaction: eventId={}, accountId={}, type={}, amount={}",
                request.getEventId(), accountId, request.getType(), request.getAmount());

        Account account = accountRepository.findById(accountId)
                .orElseGet(() -> {
                    log.info("Creating new account for accountId: {}", accountId);
                    Account newAcc = new Account(accountId, BigDecimal.ZERO, request.getCurrency());
                    return accountRepository.save(newAcc);
                });

        Transaction transaction = new Transaction(
                request.getEventId(),
                TransactionType.valueOf(request.getType()),
                request.getAmount(),
                request.getCurrency(),
                request.getEventTimestamp()
        );

        // Link the transaction to the account
        account.addTransaction(transaction);

        // Sort in memory to keep transactions in chronological order (handling out-of-order arrivals)
        account.getTransactions().sort(java.util.Comparator.comparing(Transaction::getEventTimestamp));

        // Recalculate balance from all transactions (ensures out-of-order correctness)
        BigDecimal calculatedBalance = BigDecimal.ZERO;
        for (Transaction tx : account.getTransactions()) {
            if (tx.getType() == TransactionType.CREDIT) {
                calculatedBalance = calculatedBalance.add(tx.getAmount());
            } else if (tx.getType() == TransactionType.DEBIT) {
                calculatedBalance = calculatedBalance.subtract(tx.getAmount());
            }
        }
        account.setBalance(calculatedBalance);

        // Save account (cascades saving the transaction)
        return accountRepository.save(account);
    }

    @Transactional(readOnly = true)
    public Account getAccountDetails(String accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new AccountNotFoundException("Account not found: " + accountId));
    }

    @Transactional(readOnly = true)
    public AccountBalanceResponse getAccountBalance(String accountId) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new AccountNotFoundException("Account not found: " + accountId));
        return new AccountBalanceResponse(account.getAccountId(), account.getBalance(), account.getCurrency());
    }
}
