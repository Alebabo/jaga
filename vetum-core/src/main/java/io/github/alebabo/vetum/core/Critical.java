package io.github.alebabo.vetum.core;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an entity field whose changes matter: every proposed, applied, rejected or reverted change
 * to it is written to the {@link CriticalChangeLog}, and actions touching it need approval
 * unless they opt out.
 */
@Documented
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Critical {

    /** Why the field is critical, e.g. "money" or "payout destination". Written to the log. */
    String value() default "";
}
