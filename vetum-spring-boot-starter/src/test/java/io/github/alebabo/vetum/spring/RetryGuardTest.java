package io.github.alebabo.vetum.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.alebabo.vetum.core.Changeset;
import io.github.alebabo.vetum.core.Command;
import io.github.alebabo.vetum.core.PolicyViolationException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class RetryGuardTest {

    private final MutableClock clock = new MutableClock();
    private final RetryGuard guard = new RetryGuard(Duration.ofMinutes(10), Duration.ofHours(24), clock);
    private final Map<String, Changeset.Status> statuses = new HashMap<>();
    private final Command transfer = new Command("transfer", "{\"amount\":150,\"from\":3,\"to\":7}");

    @Test
    void sameRequestFromSameAgentIsARetryEvenAfterItWasApplied() {
        run("agent-1", transfer, null, Changeset.Status.APPLIED);

        assertThat(guard.claim("agent-1", transfer, null, statuses::get)).isEqualTo(new RetryGuard.Repeat("cs-1"));
    }

    @Test
    void otherAgentsAndOtherArgumentsAreNotRetries() {
        run("agent-1", transfer, null, Changeset.Status.PENDING);

        assertThat(guard.claim("agent-2", transfer, null, statuses::get)).isInstanceOf(RetryGuard.Fresh.class);
        assertThat(guard.claim("agent-1", new Command("transfer", "{\"amount\":151,\"from\":3,\"to\":7}"), null,
                statuses::get)).isInstanceOf(RetryGuard.Fresh.class);
    }

    @Test
    void newRequestIdRunsTheSameRequestAgainOnPurpose() {
        run("agent-1", transfer, null, Changeset.Status.APPLIED);

        assertThat(guard.claim("agent-1", transfer, "rent-february", statuses::get)).isInstanceOf(RetryGuard.Fresh.class);
    }

    @Test
    void requestIdIsExactlyIdempotentWhateverTheOutcome() {
        run("agent-1", transfer, "req-1", Changeset.Status.CONFLICT);

        assertThat(guard.claim("agent-1", transfer, "req-1", statuses::get)).isEqualTo(new RetryGuard.Repeat("cs-1"));
    }

    @Test
    void reusingRequestIdForOtherArgumentsIsAnError() {
        run("agent-1", transfer, "req-1", Changeset.Status.PENDING);
        Command other = new Command("transfer", "{\"amount\":999,\"from\":3,\"to\":7}");

        assertThatThrownBy(() -> guard.claim("agent-1", other, "req-1", statuses::get))
                .isInstanceOf(PolicyViolationException.class).hasMessageContaining("different request");
    }

    @Test
    void retryIsAllowedAfterConflictOrUndoButNotAfterRejection() {
        run("agent-1", transfer, null, Changeset.Status.CONFLICT);
        assertThat(guard.claim("agent-1", transfer, null, statuses::get)).isInstanceOf(RetryGuard.Fresh.class);

        RetryGuard guard2 = new RetryGuard(Duration.ofMinutes(10), Duration.ofHours(24), clock);
        complete(guard2, guard2.claim("agent-1", transfer, null, statuses::get), "cs-r", Changeset.Status.REVERTED);
        assertThat(guard2.claim("agent-1", transfer, null, statuses::get)).isInstanceOf(RetryGuard.Fresh.class);

        RetryGuard guard3 = new RetryGuard(Duration.ofMinutes(10), Duration.ofHours(24), clock);
        complete(guard3, guard3.claim("agent-1", transfer, null, statuses::get), "cs-x", Changeset.Status.REJECTED);
        assertThat(guard3.claim("agent-1", transfer, null, statuses::get)).isEqualTo(new RetryGuard.Repeat("cs-x"));
    }

    @Test
    void sameRequestAfterTheWindowIsNew() {
        run("agent-1", transfer, null, Changeset.Status.APPLIED);
        clock.advance(Duration.ofMinutes(11));

        assertThat(guard.claim("agent-1", transfer, null, statuses::get)).isInstanceOf(RetryGuard.Fresh.class);
    }

    @Test
    void retryWhileTheFirstIsStillRunningIsRefusedAndFailureFreesTheRequest() {
        RetryGuard.Fresh first = (RetryGuard.Fresh) guard.claim("agent-1", transfer, null, statuses::get);

        assertThatThrownBy(() -> guard.claim("agent-1", transfer, null, statuses::get))
                .hasMessageContaining("still being processed");

        guard.release(first);
        assertThat(guard.claim("agent-1", transfer, null, statuses::get)).isInstanceOf(RetryGuard.Fresh.class);
    }

    @Test
    void concurrentIdenticalCallsRunOnce() throws Exception {
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                start.await();
                try {
                    return guard.claim("agent-1", transfer, null, statuses::get);
                } catch (PolicyViolationException inFlight) {
                    return inFlight;
                }
            }));
        }
        start.countDown();
        int fresh = 0;
        for (Future<Object> result : results) {
            if (result.get() instanceof RetryGuard.Fresh) {
                fresh++;
            }
        }
        pool.shutdown();

        assertThat(fresh).isEqualTo(1);
    }

    private void run(String agent, Command command, String requestId, Changeset.Status outcome) {
        complete(guard, guard.claim(agent, command, requestId, statuses::get), "cs-1", outcome);
    }

    private void complete(RetryGuard target, RetryGuard.Claim claim, String changesetId, Changeset.Status outcome) {
        target.complete((RetryGuard.Fresh) claim, changesetId);
        statuses.put(changesetId, outcome);
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-13T12:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
