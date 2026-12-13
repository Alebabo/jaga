package io.github.alebabo.jaga.spring.testapp;

import io.github.alebabo.jaga.core.AgentExposed;
import org.springframework.data.jpa.repository.JpaRepository;

@AgentExposed(name = "price", description = "negotiated unit price of a part", writes = true,
        readOnly = "currency", maxResults = 2)
public interface PurchasePriceRepository extends JpaRepository<PurchasePrice, Long> {
}
