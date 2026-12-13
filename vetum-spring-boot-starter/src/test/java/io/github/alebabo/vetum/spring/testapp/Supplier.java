package io.github.alebabo.vetum.spring.testapp;

import io.github.alebabo.vetum.core.AccessLogged;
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

    @AccessLogged("contact")
    String name;
    @AccessLogged("PII")
    String iban;
    String internalNote;
    String country;

    protected Supplier() {
    }

    public Supplier(String name, String iban, String internalNote, String country) {
        this.name = name;
        this.iban = iban;
        this.internalNote = internalNote;
        this.country = country;
    }

    public Long getId() {
        return id;
    }
}
