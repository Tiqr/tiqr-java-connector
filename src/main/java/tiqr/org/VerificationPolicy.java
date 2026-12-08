package tiqr.org;

import org.springframework.util.Assert;

import java.time.Duration;

/**
 * Limits on verifying tiqr (OCRA) responses. The response has only 10^6 possible values, so it must never be
 * possible to make an unlimited number of guesses.
 *
 * @param maxAttemptsPerAuthentication maximum number of verifications for one authentication (sessionKey). After
 *                                     that the authentication is {@link tiqr.org.model.AuthenticationStatus#FAILED}
 * @param authenticationTimeToLive     how long after creation an authentication can still be verified
 * @param freeConsecutiveFailures      number of consecutive failures for one user (across all authentications)
 *                                     before the user is blocked
 * @param initialBlockDuration         block after the first failure beyond freeConsecutiveFailures. Every next
 *                                     failure doubles the block
 * @param maxBlockDuration             the maximum duration of a temporary block
 * @param maxConsecutiveFailures       after this number of consecutive failures the user is blocked permanently,
 *                                     until {@link TiqrService#resetBlock(String)} or a new registration
 *                                     (NIST SP 800-63B: at most 100)
 */
public record VerificationPolicy(int maxAttemptsPerAuthentication,
                                 Duration authenticationTimeToLive,
                                 int freeConsecutiveFailures,
                                 Duration initialBlockDuration,
                                 Duration maxBlockDuration,
                                 int maxConsecutiveFailures) {

    /**
     * A permanent block, still storable as a date
     */
    public static final Duration PERMANENT_BLOCK = Duration.ofDays(365L * 100);

    /*
     * The authenticationTimeToLive of 15 minutes matches the polling timeout of the eduID GUI's before 4.0.0, so this
     * library can be used as drop-in replacement. The number of guesses is bounded by the other limits.
     */
    public static final VerificationPolicy DEFAULT = new VerificationPolicy(
            3,
            Duration.ofMinutes(15),
            3,
            Duration.ofMinutes(1),
            Duration.ofHours(24),
            100);

    public VerificationPolicy {
        Assert.isTrue(maxAttemptsPerAuthentication > 0, "maxAttemptsPerAuthentication must be > 0");
        Assert.isTrue(freeConsecutiveFailures >= 0, "freeConsecutiveFailures must be >= 0");
        Assert.isTrue(maxConsecutiveFailures > freeConsecutiveFailures, "maxConsecutiveFailures must be > freeConsecutiveFailures");
        Assert.notNull(authenticationTimeToLive, "authenticationTimeToLive is null");
        Assert.notNull(initialBlockDuration, "initialBlockDuration is null");
        Assert.notNull(maxBlockDuration, "maxBlockDuration is null");
        Assert.isTrue(!authenticationTimeToLive.isNegative() && !authenticationTimeToLive.isZero(), "authenticationTimeToLive must be positive");
        Assert.isTrue(!initialBlockDuration.isNegative() && !initialBlockDuration.isZero(), "initialBlockDuration must be positive");
        Assert.isTrue(maxBlockDuration.compareTo(initialBlockDuration) >= 0, "maxBlockDuration must be >= initialBlockDuration");
    }

    /**
     * @param consecutiveFailures the number of consecutive failures, including the current one
     * @return the duration the user is blocked, {@link Duration#ZERO} when not blocked and
     * {@link #PERMANENT_BLOCK} when maxConsecutiveFailures is reached
     */
    public Duration blockDuration(int consecutiveFailures) {
        if (consecutiveFailures >= maxConsecutiveFailures) {
            return PERMANENT_BLOCK;
        }
        int exceeding = consecutiveFailures - freeConsecutiveFailures;
        if (exceeding <= 0) {
            return Duration.ZERO;
        }
        // Prevent overflow, the maxBlockDuration is reached long before
        int shift = Math.min(exceeding - 1, 30);
        Duration duration = initialBlockDuration.multipliedBy(1L << shift);
        return duration.compareTo(maxBlockDuration) > 0 ? maxBlockDuration : duration;
    }
}
