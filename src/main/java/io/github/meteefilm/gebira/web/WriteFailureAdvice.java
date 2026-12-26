package io.github.meteefilm.gebira.web;

import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(assignableTypes = BaseRestController.class)
public final class WriteFailureAdvice {
    public record MissingWrite(int errorcode, String errormessage, Object data) {}

    @ExceptionHandler(WriteFailureException.class)
    public MissingWrite missing(WriteFailureException error) {
        return new MissingWrite(1, error.getMessage(), null);
    }
}
