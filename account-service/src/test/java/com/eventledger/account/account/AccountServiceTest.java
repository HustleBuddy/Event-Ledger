package com.eventledger.account.account;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
public class AccountServiceTest {

    @Autowired
    private AccountService accountService;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @BeforeEach
    public void setup() {
        transactionRepository.deleteAll();
        accountRepository.deleteAll();
    }

    @Test
    public void testApplyTransaction_NewAccountCredit() {
        TransactionRequest req = new TransactionRequest("tx-1", "CREDIT", new BigDecimal("100.00"), "USD", Instant.now());
        Account account = accountService.applyTransaction("acct-1", req);

        assertNotNull(account);
        assertEquals("acct-1", account.getAccountId());
        assertEquals(0, new BigDecimal("100.00").compareTo(account.getBalance()));
        assertEquals(1, account.getTransactions().size());
        assertEquals("tx-1", account.getTransactions().get(0).getEventId());
    }

    @Test
    public void testApplyTransaction_Idempotency() {
        TransactionRequest req1 = new TransactionRequest("tx-1", "CREDIT", new BigDecimal("100.00"), "USD", Instant.now());
        accountService.applyTransaction("acct-1", req1);

        // Submit the same transaction again - should just return the existing account status without modifications
        Account account = accountService.applyTransaction("acct-1", req1);
        assertNotNull(account);
        assertEquals("acct-1", account.getAccountId());
        assertEquals(0, new BigDecimal("100.00").compareTo(account.getBalance()));
        assertEquals(1, transactionRepository.count());
    }

    @Test
    public void testApplyTransaction_OutOfOrder() {
        // We will send three transactions:
        // tx1: CREDIT 150.00, timestamp: 2026-05-15T14:00:00Z
        // tx2: DEBIT 50.00, timestamp: 2026-05-15T14:10:00Z
        // tx3: CREDIT 100.00, timestamp: 2026-05-15T14:05:00Z (arrives out of order!)
        
        Instant t1 = Instant.parse("2026-05-15T14:00:00Z");
        Instant t2 = Instant.parse("2026-05-15T14:10:00Z");
        Instant t3 = Instant.parse("2026-05-15T14:05:00Z");

        TransactionRequest req1 = new TransactionRequest("tx-1", "CREDIT", new BigDecimal("150.00"), "USD", t1);
        TransactionRequest req2 = new TransactionRequest("tx-2", "DEBIT", new BigDecimal("50.00"), "USD", t2);
        TransactionRequest req3 = new TransactionRequest("tx-3", "CREDIT", new BigDecimal("100.00"), "USD", t3);

        // Apply tx1
        Account acc = accountService.applyTransaction("acct-out", req1);
        assertEquals(0, new BigDecimal("150.00").compareTo(acc.getBalance()));

        // Apply tx2
        acc = accountService.applyTransaction("acct-out", req2);
        assertEquals(0, new BigDecimal("100.00").compareTo(acc.getBalance()));

        // Apply tx3 (out of order timestamp, but should be computed correctly)
        acc = accountService.applyTransaction("acct-out", req3);
        
        // Final balance: 150 - 50 + 100 = 200
        assertEquals(0, new BigDecimal("200.00").compareTo(acc.getBalance()));

        // Transactions list should be chronologically ordered by eventTimestamp because of @OrderBy in entity
        assertEquals("tx-1", acc.getTransactions().get(0).getEventId());
        assertEquals("tx-3", acc.getTransactions().get(1).getEventId());
        assertEquals("tx-2", acc.getTransactions().get(2).getEventId());
    }
}
