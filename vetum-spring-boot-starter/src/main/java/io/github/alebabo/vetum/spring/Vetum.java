package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.Change;
import io.github.alebabo.vetum.core.Changeset;
import io.github.alebabo.vetum.core.ChangesetHasher;
import io.github.alebabo.vetum.core.ChangesetStore;
import io.github.alebabo.vetum.core.Command;
import io.github.alebabo.vetum.core.CriticalChangeLog;
import io.github.alebabo.vetum.core.DiffRenderer;
import io.github.alebabo.vetum.core.FieldPolicy;
import io.github.alebabo.vetum.core.PolicyViolationException;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Entry point for staged writes: propose, approve, reject, revert and verify changesets.
 * <p>
 * A proposal runs the agent's work in its own transaction, records every row Hibernate flushes,
 * and rolls back. Nothing reaches the database until {@link #approve(String)}, which callers must
 * only expose to humans. Action proposals are re-executed on approval, so the action's own
 * validation runs again against current data; row proposals are replayed with a conflict check.
 */
public class Vetum {

    private static final Logger log = LoggerFactory.getLogger(Vetum.class);

    private final EntityManager entityManager;
    private final ChangesetStore store;
    private final ChangeCapture capture;
    private final ExposedEntities entities;
    private final AgentActions actions;
    private final CriticalFields criticalFields;
    private final CriticalChangeLog criticalLog;
    private final ChangeApplier applier;
    private final TransactionTemplate isolatedTransaction;
    private final Clock clock;
    private final RetryGuard retryGuard;
    private final Map<String, Changeset> pending = new ConcurrentHashMap<>();

    public Vetum(EntityManager entityManager, EntityAccess access, ChangesetStore store, ChangeCapture capture,
                 ExposedEntities entities, AgentActions actions, CriticalFields criticalFields,
                 CriticalChangeLog criticalLog, PlatformTransactionManager transactionManager, Clock clock,
                 Duration retryWindow, Duration requestIdRetention) {
        this.entityManager = entityManager;
        this.store = store;
        this.capture = capture;
        this.entities = entities;
        this.actions = actions;
        this.criticalFields = criticalFields;
        this.criticalLog = criticalLog;
        this.applier = new ChangeApplier(entityManager, access, entities);
        this.isolatedTransaction = new TransactionTemplate(transactionManager);
        this.isolatedTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
        this.retryGuard = new RetryGuard(retryWindow, requestIdRetention, clock);
    }

    /** Result of an action proposal; {@code duplicate} means it was recognised as a retry and the earlier changeset is returned. */
    public record Proposal(Changeset changeset, boolean duplicate) {
    }

    /** Runs {@code work} against a throwaway transaction and stores what it would have changed. */
    public Changeset propose(String agent, String reason, Consumer<EntityManager> work) {
        List<Change> changes = dryRun(() -> work.accept(entityManager));
        if (changes.isEmpty()) {
            throw new PolicyViolationException("The proposal does not change any data");
        }
        for (Change change : changes) {
            if (!entities.byName(change.entity()).writes()) {
                throw new PolicyViolationException("The proposal would change " + change.entity()
                        + ", which agents may not write (possibly through a cascade)");
            }
        }
        Changeset changeset = appendPending(Changeset.proposed(
                UUID.randomUUID().toString(), agent, reason, clock.instant(), changes, null));
        logCritical(CriticalChangeLog.Event.PROPOSED, changeset, changeset.changes());
        log.info("Changeset {} proposed by {}: {} change(s)", changeset.id(), agent, changes.size());
        return changeset;
    }

    /**
     * Dry-runs an action and stores the result. Depending on the action's approval mode and whether
     * critical fields change, it is applied at once or waits for a human.
     *
     * Retries are recognised by {@link RetryGuard}: they return the earlier changeset instead of running again.
     *
     * @param requestId optional idempotency key; needed to run the same request twice on purpose
     */
    public Proposal proposeAction(String agent, String reason, String actionName, Map<String, Object> arguments,
                                  String requestId) {
        AgentActions.Action action = actions.get(actionName);
        Command command = new Command(action.name(), actions.canonicalArguments(action, arguments));
        RetryGuard.Claim claim = retryGuard.claim(agent, command, requestId, id -> get(id).status());
        if (claim instanceof RetryGuard.Repeat repeat) {
            return new Proposal(get(repeat.changesetId()), true);
        }
        RetryGuard.Fresh fresh = (RetryGuard.Fresh) claim;
        try {
            Changeset changeset = run(agent, reason, action, command);
            retryGuard.complete(fresh, changeset.id());
            return new Proposal(changeset, false);
        } catch (RuntimeException e) {
            retryGuard.release(fresh);
            throw e;
        }
    }

    private Changeset run(String agent, String reason, AgentActions.Action action, Command command) {
        List<Change> changes = dryRun(() -> actions.invoke(action, command.arguments()));
        if (changes.isEmpty()) {
            throw new PolicyViolationException("The action would not change any data");
        }
        boolean needsHuman = switch (action.annotation().approval()) {
            case ALWAYS -> true;
            case NEVER -> false;
            case IF_CRITICAL -> criticalFields.touchesCritical(changes);
        };
        if (!needsHuman) {
            // Executed and stored as APPLIED in one go, so reviewers never see it pending
            List<Change> applied = commit(() -> actions.invoke(action, command.arguments()));
            Changeset changeset = store.append(new Changeset(UUID.randomUUID().toString(), agent, reason,
                    clock.instant(), changes, Changeset.Status.APPLIED, null, null, null, null, applied, command,
                    clock.instant()));
            logCritical(CriticalChangeLog.Event.APPLIED, changeset, applied);
            return changeset;
        }
        Changeset changeset = appendPending(Changeset.proposed(UUID.randomUUID().toString(), agent, reason,
                clock.instant(), changes, null, command));
        logCritical(CriticalChangeLog.Event.PROPOSED, changeset, changeset.changes());
        return changeset;
    }

    /** Changesets waiting for a human, oldest first. */
    public List<Changeset> pending() {
        return pending.values().stream().sorted(Comparator.comparing(Changeset::createdAt)).toList();
    }

    /** Applies a pending changeset, or marks it {@code CONFLICT} if the data or the action's checks no longer allow it. */
    public synchronized Changeset approve(String id) {
        Changeset changeset = require(id, Changeset.Status.PENDING);
        List<Change> applied;
        try {
            if (changeset.command() != null) {
                AgentActions.Action action = actions.get(changeset.command().action());
                applied = commit(() -> actions.invoke(action, changeset.command().arguments()));
            } else {
                applied = commit(() -> changeset.changes().forEach(applier::apply));
            }
        } catch (RuntimeException e) {
            if (changeset.command() == null && !(e instanceof ConflictException)) {
                throw e;
            }
            String note = changeset.command() != null && !(e instanceof ConflictException)
                    ? "Action refused on approval: " + e.getMessage() : e.getMessage();
            log.info("Changeset {} conflicts: {}", id, note);
            Changeset conflicted = setStatus(id, Changeset.Status.CONFLICT, note, null);
            logCritical(CriticalChangeLog.Event.CONFLICT, conflicted, conflicted.changes());
            return conflicted;
        }
        Changeset result = setStatus(id, Changeset.Status.APPLIED, null, applied);
        logCritical(CriticalChangeLog.Event.APPLIED, result, applied);
        log.info("Changeset {} applied", id);
        return result;
    }

    public synchronized Changeset reject(String id, String note) {
        require(id, Changeset.Status.PENDING);
        Changeset rejected = setStatus(id, Changeset.Status.REJECTED, note, null);
        logCritical(CriticalChangeLog.Event.REJECTED, rejected, rejected.changes());
        return rejected;
    }

    /**
     * Undoes an applied changeset. Actions with an {@code undo} method are compensated by calling it;
     * everything else applies the inverse row changes. Either way the undo is a new changeset, and if
     * it cannot run it ends up in {@code CONFLICT} while the original stays applied.
     */
    public synchronized Changeset revert(String id) {
        Changeset original = require(id, Changeset.Status.APPLIED);
        List<Change> inverse = new ArrayList<>();
        for (Change change : original.applied()) {
            inverse.add(change.inverse());
        }
        Collections.reverse(inverse);
        AgentActions.Action action = original.command() == null ? null : actions.get(original.command().action());
        boolean compensate = action != null && action.undo() != null;
        Command command = compensate
                ? new Command(action.name() + ".undo", original.command().arguments()) : null;
        Changeset revert = appendPending(Changeset.proposed(UUID.randomUUID().toString(), "vetum",
                "Revert of " + id, clock.instant(), inverse, id, command));
        try {
            List<Change> applied = compensate
                    ? commit(() -> actions.invokeUndo(action, original.command().arguments()))
                    : commit(() -> inverse.forEach(change -> applier.apply(change, false)));
            Changeset reverted = setStatus(id, Changeset.Status.REVERTED, "Reverted by " + revert.id(), null);
            logCritical(CriticalChangeLog.Event.REVERTED, reverted, reverted.applied());
            log.info("Changeset {} reverted by {}", id, revert.id());
            Changeset done = setStatus(revert.id(), Changeset.Status.APPLIED, null, applied);
            logCritical(CriticalChangeLog.Event.APPLIED, done, applied);
            return done;
        } catch (RuntimeException e) {
            if (!compensate && !(e instanceof ConflictException)) {
                // Don't leave the revert pending: nobody could approve it, and it would block nothing
                setStatus(revert.id(), Changeset.Status.REJECTED, "Undo failed: " + e.getMessage(), null);
                throw e;
            }
            return setStatus(revert.id(), Changeset.Status.CONFLICT, e.getMessage(), null);
        }
    }

    /**
     * Outcome of {@link #rollback}, by original changeset id.
     *
     * @param failed  id -> why the undo did not run (e.g. a conflict); these stay applied
     * @param skipped the agent's changesets in range that were not applied, e.g. pending or rejected
     */
    public record RollbackReport(String agent, Instant since, List<String> reverted, Map<String, String> failed,
                                 List<String> skipped) {
    }

    /**
     * Reverts every applied changeset of {@code agent} created at or after {@code since} (all if null),
     * in reverse order of application, each through {@link #revert}. A failure is reported and the rest still run.
     */
    public synchronized RollbackReport rollback(String agent, Instant since) {
        if (agent == null || agent.isBlank()) {
            throw new IllegalArgumentException("agent is required");
        }
        List<String> reverted = new ArrayList<>();
        Map<String, String> failed = new LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();
        List<Changeset> toRevert = new ArrayList<>();
        for (Changeset changeset : store.all().reversed()) {
            if (!agent.equals(changeset.agent()) || (since != null && changeset.createdAt().isBefore(since))) {
                continue;
            }
            if (changeset.status() == Changeset.Status.APPLIED) {
                toRevert.add(changeset);
            } else {
                skipped.add(changeset.id());
            }
        }
        // Approvals can come in any order, so undo by when the changes were committed, not when proposed
        toRevert.sort(Comparator.comparing(Changeset::appliedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        for (Changeset changeset : toRevert) {
            try {
                Changeset undo = revert(changeset.id());
                if (undo.status() == Changeset.Status.APPLIED) {
                    reverted.add(changeset.id());
                } else {
                    failed.put(changeset.id(), undo.note());
                }
            } catch (RuntimeException e) {
                failed.put(changeset.id(), String.valueOf(e.getMessage()));
            }
        }
        log.info("Rollback of {}: {} reverted, {} failed, {} skipped", agent, reverted.size(), failed.size(),
                skipped.size());
        return new RollbackReport(agent, since, reverted, failed, skipped);
    }

    /** Changesets proposed by one agent, in insertion order. */
    public List<Changeset> byAgent(String agent) {
        return store.all().stream().filter(c -> agent.equals(c.agent())).toList();
    }

    public Changeset get(String id) {
        return store.find(id).orElseThrow(() -> new NoSuchElementException("No changeset " + id));
    }

    public List<Changeset> all() {
        return store.all();
    }

    /** Index of the first tampered changeset, or -1 if the hash chain is intact. */
    public int verify() {
        return ChangesetHasher.firstBrokenLink(store.all());
    }

    /** Diff for human reviewers: entities not exposed to agents are shown in full. */
    public String diff(Changeset changeset) {
        return DiffRenderer.render(changeset, name -> entities.find(name).map(ExposedEntity::policy)
                .orElse(FieldPolicy.open()));
    }

    /** Diff for the agent: entities not exposed to it are fully masked. */
    public String agentDiff(Changeset changeset) {
        return DiffRenderer.render(changeset, name -> entities.find(name).map(ExposedEntity::policy).orElse(null));
    }

    private Changeset appendPending(Changeset proposed) {
        Changeset stored = store.append(proposed);
        pending.put(stored.id(), stored);
        return stored;
    }

    private Changeset setStatus(String id, Changeset.Status status, String note, List<Change> applied) {
        Changeset updated = store.updateStatus(id, status, note, applied,
                status == Changeset.Status.APPLIED ? clock.instant() : null);
        if (status != Changeset.Status.PENDING) {
            pending.remove(id);
        }
        return updated;
    }

    private void logCritical(CriticalChangeLog.Event event, Changeset changeset, List<Change> changes) {
        for (Change change : changes) {
            for (String field : change.changedFields()) {
                String why = criticalFields.reason(change.entity(), field);
                if (why != null) {
                    criticalLog.record(new CriticalChangeLog.Entry(clock.instant(), event, changeset.id(),
                            changeset.hash(), changeset.agent(),
                            changeset.command() == null ? null : changeset.command().action(), changeset.reason(),
                            change.entity(), change.id(), field, change.before().get(field), change.after().get(field),
                            why));
                }
            }
        }
    }

    private List<Change> dryRun(Runnable work) {
        return isolatedTransaction.execute(status -> {
            status.setRollbackOnly();
            return recorded(work);
        });
    }

    private List<Change> commit(Runnable work) {
        try {
            return isolatedTransaction.execute(status -> recorded(work));
        } catch (OptimisticLockingFailureException e) {
            throw new ConflictException("A row was modified concurrently: " + e.getMessage());
        }
    }

    private List<Change> recorded(Runnable work) {
        List<Change> changes;
        capture.begin();
        try {
            work.run();
            entityManager.flush();
        } finally {
            // end() must run even on failure, or the thread keeps recording
            changes = capture.end();
        }
        return changes;
    }

    private Changeset require(String id, Changeset.Status expected) {
        Changeset changeset = get(id);
        if (changeset.status() != expected) {
            throw new IllegalStateException("Changeset " + id + " is " + changeset.status() + ", expected " + expected);
        }
        return changeset;
    }
}
