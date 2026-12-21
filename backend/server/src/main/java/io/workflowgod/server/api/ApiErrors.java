package io.workflowgod.server.api;

import io.workflowgod.core.engine.EngineException;
import org.springframework.beans.TypeMismatchException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

/** Every error comes back as { message, fieldErrors } with a plain message the screen can show as is. */
@RestControllerAdvice
public class ApiErrors {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ApiErrors.class);

    private final int maxUploadMb;

    public ApiErrors() {
        this(25);
    }

    @Autowired
    public ApiErrors(@Value("${workflow-god.upload-max-mb:25}") int maxUploadMb) {
        this.maxUploadMb = maxUploadMb;
    }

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

    /** A body that isn't valid JSON or doesn't fit: say so plainly, without the parser's details. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorBody> unreadable(Exception e) {
        return ResponseEntity.badRequest().body(new ErrorBody("That request couldn't be read. Reload the page and try again", Map.of()));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorBody> tooBig(Exception e) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(new ErrorBody("That file is too big. Files can be up to " + maxUploadMb + " MB", Map.of()));
    }

    /** A value in the address of the wrong kind, like a case id that isn't one. */
    @ExceptionHandler(TypeMismatchException.class)
    public ResponseEntity<ErrorBody> wrongKind(Exception e) {
        return ResponseEntity.badRequest().body(new ErrorBody("That address isn't right. Check the link and try again", Map.of()));
    }

    /** Spring's own errors (a missing address, a wrong method) keep their status with a plain message. */
    private static ResponseEntity<ErrorBody> spring(ErrorResponse e) {
        int code = e.getStatusCode().value();
        String message = switch (code) {
            case 400 -> "That request is missing something. Reload the page and try again";
            case 404 -> "There's nothing at that address";
            case 405 -> "That isn't something this address does";
            case 415 -> "That request is in a form this address doesn't take";
            default -> code >= 500 ? "Something went wrong on our side. Please try again" : "That request couldn't be handled";
        };
        return ResponseEntity.status(code).body(new ErrorBody(message, Map.of()));
    }

    /**
     * Anything unexpected: a plain message with a short reference that is also in the server log,
     * so an admin can find what happened. No internal details go back to the screen.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorBody> unexpected(Exception e) {
        if (e instanceof ErrorResponse er && er.getStatusCode().value() < 500) {
            return spring(er);
        }
        if (clientWentAway(e)) {
            // The browser closed the page mid-answer (common with the chat's live stream): nothing to tell anyone.
            log.debug("Client went away: {}", e.toString());
            return null;
        }
        String ref = UUID.randomUUID().toString().substring(0, 8);
        log.error("Unexpected error, reference {}", ref, e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(new ErrorBody(
                "Something went wrong on our side. Please try again. If it keeps happening, give your admin this reference: " + ref, Map.of()));
    }

    private static boolean clientWentAway(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String n = t.getClass().getName();
            if (n.endsWith("AsyncRequestNotUsableException") || n.endsWith("ClientAbortException") || n.endsWith("EofException")) {
                return true;
            }
            if (t instanceof IOException && t.getMessage() != null
                    && (t.getMessage().contains("Broken pipe") || t.getMessage().contains("Connection reset by peer"))) {
                return true;
            }
        }
        return false;
    }
}
