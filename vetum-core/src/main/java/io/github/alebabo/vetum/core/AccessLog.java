package io.github.alebabo.vetum.core;

import java.time.Instant;
import java.util.List;

/**
 * Receives one entry per {@link AccessLogged} field per row handed to an agent.
 */
public interface AccessLog {

    enum Event { READ }

    /**
     * @param session  the agent's session, if the caller passed one
     * @param tool     the tool call that returned the field
     * @param reason   why the agent made the call, if it said
     * @param withheld the field was masked: the agent learned it exists, not its value
     */
    record Entry(
            Instant at,
            Event event,
            String agent,
            String session,
            String tool,
            String reason,
            String entity,
            Object id,
            String field,
            boolean withheld,
            String whyLogged) {
    }

    void record(Entry entry);

    /** Recent entries of one agent, oldest first, as far as the implementation keeps them. */
    default List<Entry> recent(String agent) {
        return List.of();
    }
}
