package tiqr.org;

import java.time.Instant;

/**
 * Thrown when the user has too many consecutive failed authentication verifications and is temporarily blocked.
 */
public class TiqrBlockedException extends TiqrException {

    private final Instant blockedUntil;

    public TiqrBlockedException(String message, Instant blockedUntil) {
        super(message);
        this.blockedUntil = blockedUntil;
    }

    public Instant getBlockedUntil() {
        return blockedUntil;
    }
}
