# tiqr-java-connector

This java library provides functions to implement the tiqr-protocol in java applications.

More information on Tiqr can be found [on the tiqr website](https://tiqr.org/technical/).

## Verification limits

The tiqr response has only 10^6 possible values, so `DefaultTiqrService#postAuthentication` limits the number of
verifications with a `VerificationPolicy`:

| Setting | Default | Meaning |
| --- | --- | --- |
| `maxAttemptsPerAuthentication` | 3 | Verifications per authentication, then the authentication is `FAILED` |
| `authenticationTimeToLive` | 15 minutes | Authentications older than this can not be verified |
| `freeConsecutiveFailures` | 3 | Consecutive failures of a user, across all authentications, before the user is blocked |
| `initialBlockDuration` | 1 minute | First block, doubled for every next failure |
| `maxBlockDuration` | 24 hours | Maximum temporary block |
| `maxConsecutiveFailures` | 100 | Consecutive failures after which the user is blocked permanently (NIST SP 800-63B) |

A permanent block is lifted by `TiqrService#resetBlock` or by a new registration (deactivating and re-enrolling the
app). Blocked verifications do not count as failures, so retrying while blocked does not extend the block.

Every verification is reserved before the response is checked, using the atomic `@Query` / `@Update` methods of
`AuthenticationRepository` and `RegistrationRepository`. A Spring Data MongoDB repository that extends these interfaces
implements them automatically; any other implementation must implement them atomically.
