package io.github.alebabo.vetum.demo;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Version;

@Entity
public class Part {

    @Id
    @GeneratedValue
    Long id;

    @Version
    Long version;

    String partNumber;
    String description;
    String category;
    String unit;

    protected Part() {
    }

    public Part(String partNumber, String description, String category, String unit) {
        this.partNumber = partNumber;
        this.description = description;
        this.category = category;
        this.unit = unit;
    }
}
