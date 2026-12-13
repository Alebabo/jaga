package io.github.alebabo.vetum.demo;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Version;

@Entity
public class Supplier {

    @Id
    @GeneratedValue
    Long id;

    @Version
    Long version;

    String name;
    String country;
    String iban;
    String rating;
    String internalNote;

    protected Supplier() {
    }

    public Supplier(String name, String country, String iban, String rating, String internalNote) {
        this.name = name;
        this.country = country;
        this.iban = iban;
        this.rating = rating;
        this.internalNote = internalNote;
    }
}
