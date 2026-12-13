package io.github.alebabo.vetum.core;

/**
 * An agent asked for something its policy forbids. The message is returned to the agent,
 * so it should say what is allowed instead.
 */
public class PolicyViolationException extends RuntimeException {

    public PolicyViolationException(String message) {
        super(message);
    }
}
