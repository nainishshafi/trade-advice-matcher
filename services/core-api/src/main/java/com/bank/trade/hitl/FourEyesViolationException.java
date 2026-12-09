package com.bank.trade.hitl;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Thrown when 4-eyes separation of duties is violated (checker_id == maker_id or checker_id == "SYSTEM").
 */
@ResponseStatus(HttpStatus.FORBIDDEN)
public class FourEyesViolationException extends RuntimeException {

    public FourEyesViolationException(String message) {
        super(message);
    }
}
