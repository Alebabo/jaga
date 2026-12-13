package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.AccessLog;
import io.github.alebabo.vetum.core.Changeset;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Review API for humans. Protect {@code /vetum/**} with your application's security:
 * whoever can call it can approve agent writes.
 */
@RestController
@RequestMapping("${vetum.api.path:/vetum}")
public class VetumController {

    private final Vetum vetum;
    private final AccessLog accessLog;

    public VetumController(Vetum vetum, AccessLog accessLog) {
        this.vetum = vetum;
        this.accessLog = accessLog;
    }

    public record ChangesetView(String id, Changeset.Status status, String agent, String reason, Instant createdAt,
                                String revertOf, String note, String hash, String previousHash, String diff) {
    }

    public record RejectRequest(String note) {
    }

    /** An agent's changesets (newest first) and its recent logged reads. */
    public record Activity(String agent, List<ChangesetView> changesets, List<AccessLog.Entry> reads) {
    }

    @GetMapping("/changesets")
    public List<ChangesetView> list() {
        return vetum.all().reversed().stream().map(this::view).toList();
    }

    @GetMapping("/changesets/{id}")
    public ChangesetView get(@PathVariable String id) {
        return view(vetum.get(id));
    }

    @PostMapping("/changesets/{id}/approve")
    public ChangesetView approve(@PathVariable String id) {
        return view(vetum.approve(id));
    }

    @PostMapping("/changesets/{id}/reject")
    public ChangesetView reject(@PathVariable String id, @RequestBody(required = false) RejectRequest request) {
        return view(vetum.reject(id, request == null ? null : request.note()));
    }

    @PostMapping("/changesets/{id}/revert")
    public ChangesetView revert(@PathVariable String id) {
        return view(vetum.revert(id));
    }

    /**
     * Undoes everything the agent applied since {@code since} (ISO-8601 instant), newest first.
     * The agent is a query parameter because ids may contain slashes.
     */
    @PostMapping("/rollback")
    public Vetum.RollbackReport rollback(@RequestParam String agent,
                                         @RequestParam(required = false) Instant since) {
        return vetum.rollback(agent, since);
    }

    @GetMapping("/activity")
    public Activity activity(@RequestParam String agent) {
        return new Activity(agent, vetum.byAgent(agent).reversed().stream().map(this::view).toList(),
                accessLog.recent(agent));
    }

    @GetMapping("/verify")
    public Map<String, Object> verify() {
        int broken = vetum.verify();
        return broken < 0 ? Map.of("intact", true) : Map.of("intact", false, "firstBrokenIndex", broken);
    }

    @ExceptionHandler(NoSuchElementException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> notFound(NoSuchElementException e) {
        return Map.of("error", e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> badRequest(IllegalArgumentException e) {
        return Map.of("error", String.valueOf(e.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> wrongState(IllegalStateException e) {
        return Map.of("error", e.getMessage());
    }

    private ChangesetView view(Changeset c) {
        return new ChangesetView(c.id(), c.status(), c.agent(), c.reason(), c.createdAt(), c.revertOf(), c.note(),
                c.hash(), c.previousHash(), vetum.diff(c));
    }
}
