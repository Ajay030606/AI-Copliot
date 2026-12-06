package com.copilot.video.ai;

import com.copilot.video.common.ApiException;
import org.springframework.http.HttpStatus;

/** Thrown when an operation is ambiguous (missing target, unclear range): the assistant asks instead of guessing. */
public class ClarifyException extends ApiException {
    public ClarifyException(String question) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, question);
    }
}
