package io.github.alebabo.vetum.core;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Exposes a service method to agents as a tool. The method runs with its normal validation,
 * first as a dry run whose effects are rolled back and shown as a diff, then again for real once
 * approved. Prefer this over raw entity writes wherever the code guards invariants.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AgentAction {

    /** Tool name. Defaults to the method name in snake case. */
    String name() default "";

    /** What the action does, written for the agent. */
    String description();

    Approval approval() default Approval.IF_CRITICAL;

    /**
     * Name of a method on the same bean, taking the same parameters, that compensates this action.
     * Without it, undo replays the inverse row changes and conflicts if those rows moved on.
     */
    String undo() default "";

    enum Approval {
        /** Every call waits for a human. */
        ALWAYS,
        /** Waits for a human only if the dry run changes a {@link Critical} field; otherwise applies at once. */
        IF_CRITICAL,
        /** Applies at once. Still recorded, and critical changes are still logged. */
        NEVER
    }
}
