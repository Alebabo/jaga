package io.github.alebabo.vetum.core;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a repository whose entity should be reachable by AI agents.
 * <p>
 * Reads are filtered by the field policy. Writes are never executed directly: they are
 * captured as a {@link Changeset} that a human approves outside the agent's reach.
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface AgentExposed {

    /** Tool name prefix, e.g. {@code "part"} yields {@code part_get}. Defaults to the entity name in snake case. */
    String name() default "";

    /** What the entity means in business terms. Agents read this, so write it for them. */
    String description() default "";

    /** Whether agents may propose inserts, updates and deletes. */
    boolean writes() default false;

    /** Fields returned as {@code "***"} (still known to exist, value withheld). */
    String[] masked() default {};

    /** Fields that agents can neither see nor write. */
    String[] hidden() default {};

    /** Fields agents can see but never change. */
    String[] readOnly() default {};

    /** Hard upper bound for rows returned by one list call. */
    int maxResults() default 50;
}
