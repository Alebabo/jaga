package io.github.alebabo.vetum.spring.testapp;

import io.github.alebabo.vetum.core.AgentExposed;
import org.springframework.data.jpa.repository.JpaRepository;

@AgentExposed(name = "price", description = "negotiated unit price of a part", writes = true,
        readOnly = "currency", maxResults = 2)
public interface PurchasePriceRepository extends JpaRepository<PurchasePrice, Long> {
}
