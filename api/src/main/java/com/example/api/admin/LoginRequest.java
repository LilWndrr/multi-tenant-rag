package com.example.api.admin;

public record LoginRequest(String token) {
    // Spring's DEBUG logging prints the request body object; the token must never reach a log
    @Override
    public String toString() {
        return "LoginRequest[token=***]";
    }
}
