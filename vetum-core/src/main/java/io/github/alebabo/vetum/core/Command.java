package io.github.alebabo.vetum.core;

import java.util.Objects;

/**
 * The action call behind a changeset. Approval re-executes it rather than replaying recorded rows,
 * so the action's own validation runs again against current data.
 *
 * @param arguments canonical JSON (sorted keys), so equal calls compare equal
 */
public record Command(String action, String arguments) {

    public Command {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(arguments, "arguments");
    }
}
