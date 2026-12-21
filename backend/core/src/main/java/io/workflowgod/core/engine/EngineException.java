package io.workflowgod.core.engine;

import java.util.Map;

/** An action that can't happen, with a plain reason. Field problems are listed by field key. */
public class EngineException extends RuntimeException {

    public enum Kind { NOT_ALLOWED, INVALID, NOT_FOUND, CONFLICT, TOO_MANY }

    private final Kind kind;
    private final Map<String, String> fieldErrors;

    public EngineException(Kind kind, String message) {
        this(kind, message, Map.of());
    }

    public EngineException(Kind kind, String message, Map<String, String> fieldErrors) {
        super(message);
        this.kind = kind;
        this.fieldErrors = fieldErrors;
    }

    public Kind kind() {
        return kind;
    }

    public Map<String, String> fieldErrors() {
        return fieldErrors;
    }
}
