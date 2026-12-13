package io.github.alebabo.vetum.spring.testapp;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
public class PurchasePrice {

    @Id
    @GeneratedValue
    Long id;

    @Version
    Long version;

    @ManyToOne
    Supplier supplier;

    String partNumber;
    @io.github.alebabo.vetum.core.Critical("money")
    BigDecimal price;
    String currency;
    LocalDate validFrom;

    protected PurchasePrice() {
    }

    public PurchasePrice(Supplier supplier, String partNumber, BigDecimal price, String currency, LocalDate validFrom) {
        this.supplier = supplier;
        this.partNumber = partNumber;
        this.price = price;
        this.currency = currency;
        this.validFrom = validFrom;
    }

    public Long getId() {
        return id;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public void setPrice(BigDecimal price) {
        this.price = price;
    }
}
