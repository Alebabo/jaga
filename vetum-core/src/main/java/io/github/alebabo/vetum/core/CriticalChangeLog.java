package io.github.alebabo.vetum.core;

import java.time.Instant;

/**
 * Receives one entry per critical field per changeset event.
 */
public interface CriticalChangeLog {

    enum Event { PROPOSED, APPLIED, REJECTED, CONFLICT, REVERTED }

    record Entry(
            Instant at,
            Event event,
            String changesetId,
            String changesetHash,
            String agent,
            String action,
            String reason,
            String entity,
            Object id,
            String field,
            Object before,
            Object after,
            String whyCritical) {
    }

    void record(Entry entry);
}
