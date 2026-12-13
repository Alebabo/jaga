package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.Change;
import io.github.alebabo.vetum.core.Changeset;
import io.github.alebabo.vetum.core.ChangesetHasher;
import io.github.alebabo.vetum.core.ChangesetStore;
import io.github.alebabo.vetum.core.DiffRenderer;
import io.github.alebabo.vetum.core.PolicyViolationException;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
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
 * and rolls back. Nothing reaches the database until {@link #approve(String)} replays the recorded
 * changes, which callers must only expose to humans.
 */
public class Vetum {

    private static final Logger log = LoggerFactory.getLogger(Vetum.class);

    private final EntityManager entityManager;
    private final ChangesetStore store;
    private final ChangeCapture capture;
    private final ExposedEntities entities;
    private final ChangeApplier applier;
    private final TransactionTemplate isolatedTransaction;
    private final Clock clock;

    public Vetum(EntityManager entityManager, EntityAccess access, ChangesetStore store, ChangeCapture capture,
                   ExposedEntities entities, PlatformTransactionManager transactionManager, Clock clock) {
        this.entityManager = entityManager;
        this.store = store;
        this.capture = capture;
        this.entities = entities;
        this.applier = new ChangeApplier(entityManager, access, entities);
        this.isolatedTransaction = new TransactionTemplate(transactionManager);
        this.isolatedTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /** Runs {@code work} against a throwaway transaction and stores what it would have changed. */
    public Changeset propose(String agent, String reason, Consumer<EntityManager> work) {
        List<Change> changes = isolatedTransaction.execute(status -> {
            status.setRollbackOnly();
            return recorded(() -> work.accept(entityManager));
        });
        if (changes.isEmpty()) {
            throw new PolicyViolationException("The proposal does not change any data");
        }
        for (Change change : changes) {
            if (!entities.byName(change.entity()).writes()) {
                throw new PolicyViolationException("The proposal would change " + change.entity()
                        + ", which agents may not write (possibly through a cascade)");
            }
        }
        Changeset changeset = store.append(Changeset.proposed(
                UUID.randomUUID().toString(), agent, reason, clock.instant(), changes, null));
        log.info("Changeset {} proposed by {}: {} change(s)", changeset.id(), agent, changes.size());
        return changeset;
    }

    /** Applies a pending changeset, or marks it {@code CONFLICT} if the data moved on since. */
    public synchronized Changeset approve(String id) {
        Changeset changeset = require(id, Changeset.Status.PENDING);
        try {
            List<Change> applied = replay(changeset.changes());
            log.info("Changeset {} applied", id);
            return store.updateStatus(id, Changeset.Status.APPLIED, null, applied);
        } catch (ConflictException e) {
            log.info("Changeset {} conflicts: {}", id, e.getMessage());
            return store.updateStatus(id, Changeset.Status.CONFLICT, e.getMessage(), null);
        }
    }

    public synchronized Changeset reject(String id, String note) {
        require(id, Changeset.Status.PENDING);
        return store.updateStatus(id, Changeset.Status.REJECTED, note, null);
    }

    /**
     * Undoes an applied changeset by applying its inverse as a new changeset. If the rows changed
     * since, the new changeset ends up in {@code CONFLICT} and the original stays applied.
     */
    public synchronized Changeset revert(String id) {
        Changeset original = require(id, Changeset.Status.APPLIED);
        List<Change> inverse = new ArrayList<>();
        for (Change change : original.applied()) {
            inverse.add(change.inverse());
        }
        Collections.reverse(inverse);
        Changeset revert = store.append(Changeset.proposed(UUID.randomUUID().toString(), "vetum",
                "Revert of " + id, clock.instant(), inverse, id));
        try {
            List<Change> applied = replay(inverse);
            store.updateStatus(id, Changeset.Status.REVERTED, "Reverted by " + revert.id(), null);
            log.info("Changeset {} reverted by {}", id, revert.id());
            return store.updateStatus(revert.id(), Changeset.Status.APPLIED, null, applied);
        } catch (ConflictException e) {
            return store.updateStatus(revert.id(), Changeset.Status.CONFLICT, e.getMessage(), null);
        }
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

    public String diff(Changeset changeset) {
        return DiffRenderer.render(changeset, entities::policyFor);
    }

    private List<Change> replay(List<Change> changes) {
        try {
            return isolatedTransaction.execute(status -> recorded(() -> changes.forEach(applier::apply)));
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
