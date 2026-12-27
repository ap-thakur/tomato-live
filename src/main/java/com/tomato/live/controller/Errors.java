package com.tomato.live.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

@RestControllerAdvice
public class Errors {

    private static final Logger log =
            LoggerFactory.getLogger(Errors.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<?> validation(MethodArgumentNotValidException e) {
        log.error("Validation error:", e);

        return ResponseEntity.badRequest().body(
                Map.of("error", Map.of(
                        "code", "VALIDATION_ERROR",
                        "message", "Request validation failed"
                ))
        );
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> status(ResponseStatusException e) {
        log.error("Request status error:", e);

        return ResponseEntity.status(e.getStatusCode()).body(
                Map.of("error", Map.of(
                        "code", "REQUEST_FAILED",
                        "message", e.getReason() == null
                                ? "Request failed"
                                : e.getReason()
                ))
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> other(Exception e) {


        log.error("Unexpected server error:", e);

        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("error", Map.of(
                        "code", "INTERNAL_ERROR",
                        "message", "Unexpected server error"
                )));
    }
}