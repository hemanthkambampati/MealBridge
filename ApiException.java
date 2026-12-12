package com.mealbridge;

/** An error that is safe to show to the user, with the HTTP status to send. */
public class ApiException extends RuntimeException {
    public final int status;

    public ApiException(int status, String message) {
        super(message);
        this.status = status;
    }
}
