package io.github.alebabo.vetum.core;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an entity field whose reads by agents matter: every time Vetum hands the field to an agent
 * (a read tool's result or a changeset diff), an entry goes to the {@link AccessLog}. Masked fields
 * are logged as requested but withheld. Values are never logged. Reads by your own code are not logged.
 * <p>
 * Independent of {@link Critical}, which is about writes; a field can carry both.
 */
@Documented
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AccessLogged {

    /** Why reads are logged, e.g. "PII". Written to the log. */
    String value() default "";
}
