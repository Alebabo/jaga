package io.github.alebabo.vetum.demo;

import jakarta.persistence.Column;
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

    @ManyToOne(optional = false)
    Part part;

    @ManyToOne(optional = false)
    Supplier supplier;

    @Column(precision = 12, scale = 4)
    BigDecimal unitPrice;

    String currency;
    LocalDate validFrom;

    protected PurchasePrice() {
    }

    public PurchasePrice(Part part, Supplier supplier, BigDecimal unitPrice, String currency, LocalDate validFrom) {
        this.part = part;
        this.supplier = supplier;
        this.unitPrice = unitPrice;
        this.currency = currency;
        this.validFrom = validFrom;
    }
}
