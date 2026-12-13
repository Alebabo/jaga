package io.github.alebabo.vetum.demo;

import io.github.alebabo.vetum.core.AgentExposed;
import org.springframework.data.jpa.repository.JpaRepository;

@AgentExposed(description = "an item in the material master", writes = true, readOnly = "partNumber")
public interface PartRepository extends JpaRepository<Part, Long> {
}
