package io.github.alebabo.vetum.demo;

import io.github.alebabo.vetum.core.AgentExposed;
import org.springframework.data.jpa.repository.JpaRepository;

@AgentExposed(description = "a company we buy parts from; rating A (best) to C",
        masked = "iban", hidden = "internalNote")
public interface SupplierRepository extends JpaRepository<Supplier, Long> {
}
