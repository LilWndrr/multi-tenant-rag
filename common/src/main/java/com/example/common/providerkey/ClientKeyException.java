package com.example.common.providerkey;

// A client's own provider key can't be used: refused, out of credit, or unreadable with our master key. The call is
// never made with the platform's key instead. Messages never contain the key.
public class ClientKeyException extends RuntimeException {

    public ClientKeyException(String message, Throwable cause) {
        super(message, cause);
    }
}
