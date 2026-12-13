package io.github.alebabo.vetum.demo;

import io.github.alebabo.vetum.core.AgentExposed;
import org.springframework.data.jpa.repository.JpaRepository;

@AgentExposed(name = "price", description = "negotiated unit price of a part at a supplier",
        writes = true, readOnly = "currency")
public interface PurchasePriceRepository extends JpaRepository<PurchasePrice, Long> {
}
