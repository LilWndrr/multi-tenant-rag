package com.example.api.limit;

// code is for programs, the message for people; both are sent to the client
public class DailyLimitException extends RuntimeException {

    private final String code;

    public DailyLimitException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
