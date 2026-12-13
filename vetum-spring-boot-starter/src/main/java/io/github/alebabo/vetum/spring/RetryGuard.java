package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.Changeset;
import io.github.alebabo.vetum.core.Command;
import io.github.alebabo.vetum.core.Hashing;
import io.github.alebabo.vetum.core.PolicyViolationException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Recognises agent retries so a request runs at most once.
 * <ul>
 *   <li>With a {@code requestId}: exact idempotency. The same id returns the first changeset whatever
 *       its status; reusing it with other arguments is an error.</li>
 *   <li>Without one: the same agent sending the same action with the same arguments within the window
 *       is a retry, unless the earlier attempt ended in {@code CONFLICT} or was reverted. A caller that
 *       really wants the same thing twice passes a new {@code requestId}.</li>
 * </ul>
 * A request is reserved before it runs, so concurrent duplicates are caught too. The index holds only
 * SHA-256 hashes of agent, request id and canonical arguments: fixed size per entry, and no argument
 * values (IBANs, names) kept in memory or, later, in a table.
 */
class RetryGuard {

    private static final int SWEEP_EVERY = 1024;

    /**
     * @param byRequestId  whether the key is a request id (kept longer) or the call itself
     * @param requestHash  hash of action and canonical arguments, to spot a request id reused for something else
     */
    private record Entry(boolean byRequestId, String requestHash, String changesetId, Instant at) {
    }

    /** Result of {@link #claim}: either run the request ({@link Fresh}) or return an earlier one ({@link Repeat}). */
    sealed interface Claim permits Fresh, Repeat {
    }

    record Fresh(String key, Entry reservation) implements Claim {
    }

    record Repeat(String changesetId) implements Claim {
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final AtomicInteger writes = new AtomicInteger();
    private final Duration window;
    private final Duration requestIdRetention;
    private final Clock clock;

    RetryGuard(Duration window, Duration requestIdRetention, Clock clock) {
        this.window = window;
        this.requestIdRetention = requestIdRetention;
        this.clock = clock;
    }

    Claim claim(String agent, Command command, String requestId, Function<String, Changeset.Status> statusOf) {
        String requestHash = Hashing.sha256(command.action() + "\u0000" + command.arguments());
        String key = requestId != null
                ? Hashing.sha256("id\u0000" + agent + "\u0000" + requestId)
                : Hashing.sha256("call\u0000" + agent + "\u0000" + requestHash);
        Instant now = clock.instant();
        Entry reservation = new Entry(requestId != null, requestHash, null, now);
        while (true) {
            Entry existing = entries.putIfAbsent(key, reservation);
            if (existing == null) {
                return new Fresh(key, reservation);
            }
            boolean expired = existing.at().plus(requestId != null ? requestIdRetention : window).isBefore(now);
            boolean retryAllowed = requestId == null && existing.changesetId() != null
                    && !blocksRetry(statusOf.apply(existing.changesetId()));
            if (expired || retryAllowed) {
                if (entries.replace(key, existing, reservation)) {
                    return new Fresh(key, reservation);
                }
                continue;
            }
            if (!existing.requestHash().equals(requestHash)) {
                throw new PolicyViolationException("requestId '" + requestId
                        + "' was already used for a different request; use a new requestId");
            }
            if (existing.changesetId() == null) {
                throw new PolicyViolationException("The same request is still being processed; check again shortly");
            }
            return new Repeat(existing.changesetId());
        }
    }

    void complete(Fresh claim, String changesetId) {
        Entry reserved = claim.reservation();
        entries.replace(claim.key(), reserved,
                new Entry(reserved.byRequestId(), reserved.requestHash(), changesetId, reserved.at()));
        if (writes.incrementAndGet() % SWEEP_EVERY == 0) {
            sweep();
        }
    }

    /** Frees the reservation of a request that failed, so the agent can try again. */
    void release(Fresh claim) {
        entries.remove(claim.key(), claim.reservation());
    }

    int size() {
        return entries.size();
    }

    private void sweep() {
        Instant now = clock.instant();
        entries.values().removeIf(e -> e.at().plus(e.byRequestId() ? requestIdRetention : window).isBefore(now));
    }

    /** Earlier attempts in these states make a repeat a retry; after a conflict or undo, trying again is legitimate. */
    private static boolean blocksRetry(Changeset.Status status) {
        return switch (status) {
            case PENDING, APPLIED, REJECTED -> true;
            case CONFLICT, REVERTED -> false;
        };
    }
}
