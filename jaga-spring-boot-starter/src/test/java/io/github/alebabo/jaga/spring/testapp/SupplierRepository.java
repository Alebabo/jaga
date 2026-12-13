package io.github.alebabo.jaga.spring.testapp;

import io.github.alebabo.jaga.core.AgentExposed;
import org.springframework.data.jpa.repository.JpaRepository;

@AgentExposed(description = "a company we buy from", masked = "iban", hidden = "internalNote")
public interface SupplierRepository extends JpaRepository<Supplier, Long> {
}
