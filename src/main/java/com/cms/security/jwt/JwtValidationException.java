package com.cms.security.jwt;

/** Raised for any access-token problem; the filter never authenticates on this exception. */
public class JwtValidationException extends RuntimeException {

    public enum Reason {
        MALFORMED,
        SIGNATURE_INVALID,
        EXPIRED,
        CLAIMS_INVALID
    }

    private final transient Reason reason;

    public JwtValidationException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public JwtValidationException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
