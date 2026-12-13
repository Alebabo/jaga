package io.github.alebabo.vetum.bench;

import io.github.alebabo.vetum.core.AccessLogged;
import io.github.alebabo.vetum.core.Critical;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Version;
import java.math.BigDecimal;

@Entity
public class Account {

    @Id
    Long id;

    @Version
    Long version;

    @Critical("payout destination")
    @AccessLogged("PII")
    String iban;

    String owner;

    @Critical("money")
    @Column(precision = 19, scale = 2)
    BigDecimal balance;

    String currency;

    String label;

    protected Account() {
    }
}
