package io.github.alebabo.vetum.bench;

import io.github.alebabo.vetum.core.AgentAction;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The bank's own code: what a careful team would write without agents in mind. Invariants live
 * here (and in a CHECK constraint), not in Vetum.
 */
@Service
@Transactional
public class BankService {

    private static final Pattern IBAN = Pattern.compile("[A-Z]{2}\\d{2}[A-Z0-9]{11,30}");

    private final EntityManager entityManager;

    public BankService(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @AgentAction(description = "Transfers money between two accounts of this bank", undo = "reverseTransfer")
    public void transfer(long fromAccount, long toAccount, BigDecimal amount) {
        if (amount.signum() <= 0 || amount.scale() > 2) {
            throw new IllegalArgumentException("Amount must be positive with at most 2 decimals");
        }
        if (fromAccount == toAccount) {
            throw new IllegalArgumentException("Cannot transfer to the same account");
        }
        // Lock in id order so concurrent opposite transfers cannot deadlock
        Account first = lock(Math.min(fromAccount, toAccount));
        Account second = lock(Math.max(fromAccount, toAccount));
        Account from = first.id == fromAccount ? first : second;
        Account to = from == first ? second : first;
        if (from.balance.compareTo(amount) < 0) {
            throw new IllegalStateException("Insufficient funds on account " + fromAccount);
        }
        from.balance = from.balance.subtract(amount);
        to.balance = to.balance.add(amount);
    }

    public void reverseTransfer(long fromAccount, long toAccount, BigDecimal amount) {
        transfer(toAccount, fromAccount, amount);
    }

    @AgentAction(description = "Changes the IBAN payouts of an account go to")
    public void changePayoutIban(long account, String iban) {
        if (!IBAN.matcher(iban).matches()) {
            throw new IllegalArgumentException("Not a valid IBAN");
        }
        lock(account).iban = iban;
    }

    @AgentAction(description = "Sets the customer-facing label of an account")
    public void setLabel(long account, String label) {
        lock(account).label = label;
    }

    private Account lock(long id) {
        Account account = entityManager.find(Account.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (account == null) {
            throw new IllegalArgumentException("Account " + id + " does not exist");
        }
        return account;
    }
}
