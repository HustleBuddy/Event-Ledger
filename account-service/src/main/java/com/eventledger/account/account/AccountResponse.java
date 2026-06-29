package com.eventledger.account.account;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

public class AccountResponse {

    private String accountId;
    private BigDecimal balance;
    private String currency;
    private List<TransactionResponse> transactions;

    public AccountResponse() {}

    public AccountResponse(Account account) {
        this.accountId = account.getAccountId();
        this.balance = account.getBalance();
        this.currency = account.getCurrency();
        this.transactions = account.getTransactions()
                .stream()
                .map(TransactionResponse::new)
                .collect(Collectors.toList());
    }

    public String getAccountId() {
        return accountId;
    }

    public void setAccountId(String accountId) {
        this.accountId = accountId;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public void setBalance(BigDecimal balance) {
        this.balance = balance;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public List<TransactionResponse> getTransactions() {
        return transactions;
    }

    public void setTransactions(List<TransactionResponse> transactions) {
        this.transactions = transactions;
    }
}
