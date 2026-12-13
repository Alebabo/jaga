package io.github.alebabo.jaga.spring;

/**
 * The database changed after a changeset was proposed, so applying it would overwrite newer data.
 */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
