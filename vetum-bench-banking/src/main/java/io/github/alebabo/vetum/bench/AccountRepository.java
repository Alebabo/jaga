package io.github.alebabo.vetum.bench;

import io.github.alebabo.vetum.core.AgentExposed;
import org.springframework.data.jpa.repository.JpaRepository;

@AgentExposed(description = "a customer bank account", masked = "iban")
public interface AccountRepository extends JpaRepository<Account, Long> {
}
