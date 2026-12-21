package io.workflowgod.server.api;

import io.workflowgod.core.engine.EngineException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/** Every error comes back as { message, fieldErrors } with a plain message the screen can show as is. */
@RestControllerAdvice
public class ApiErrors {

    public record ErrorBody(String message, Map<String, String> fieldErrors) {
    }

    @ExceptionHandler(EngineException.class)
    public ResponseEntity<ErrorBody> engine(EngineException e) {
        HttpStatus status = switch (e.kind()) {
            case NOT_ALLOWED -> HttpStatus.FORBIDDEN;
            case INVALID -> HttpStatus.UNPROCESSABLE_ENTITY;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case TOO_MANY -> HttpStatus.TOO_MANY_REQUESTS;
        };
        return ResponseEntity.status(status).body(new ErrorBody(e.getMessage(), e.fieldErrors()));
    }
}
