package io.github.alebabo.jaga.bench;

import io.github.alebabo.jaga.core.AgentExposed;
import org.springframework.data.jpa.repository.JpaRepository;

@AgentExposed(description = "a customer bank account", masked = "iban")
public interface AccountRepository extends JpaRepository<Account, Long> {
}
