package tiqr.org.repo;

import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.Update;
import tiqr.org.model.Authentication;

import java.time.Instant;
import java.util.Optional;

/**
 * The atomic update methods are declared with Spring Data MongoDB annotations, so a Spring Data repository
 * extending this interface implements them. Other implementations must implement them atomically.
 */
public interface AuthenticationRepository {

    Authentication save(Authentication authentication);

    Optional<Authentication> findAuthenticationBySessionKey(String sessionKey);

    /**
     * Atomically reserve one verification attempt for a verifiable (PENDING or SUSPENDED), non-expired authentication
     * with fewer than maxAttempts attempts.
     *
     * @return 1 if an attempt was reserved, 0 otherwise
     */
    @Query("{ 'sessionKey': ?0, 'status': { '$in': ['PENDING', 'SUSPENDED'] }, 'created': { '$gt': ?2 }, " +
            "'$expr': { '$lt': [ { '$ifNull': ['$verificationAttempts', 0] }, ?1 ] } }")
    @Update("{ '$inc': { 'verificationAttempts': 1 } }")
    long reserveVerificationAttempt(String sessionKey, int maxAttempts, Instant createdAfter);

    /**
     * Atomically change the status of a verifiable (PENDING or SUSPENDED) authentication. Never use
     * {@link #save(Authentication)} for a verifiable authentication, as it would overwrite the
     * verificationAttempts with a stale value.
     *
     * @param status the name of the new {@link tiqr.org.model.AuthenticationStatus}
     * @return 1 if the status was changed, 0 otherwise
     */
    @Query("{ 'sessionKey': ?0, 'status': { '$in': ['PENDING', 'SUSPENDED'] } }")
    @Update("{ '$set': { 'status': ?1, 'updated': ?2 } }")
    long updateVerifiableStatus(String sessionKey, String status, Instant updated);

    /**
     * Atomically mark a verifiable authentication as FAILED when all verification attempts are used.
     *
     * @return 1 if the authentication is marked as FAILED, 0 otherwise
     */
    @Query("{ 'sessionKey': ?0, 'status': { '$in': ['PENDING', 'SUSPENDED'] }, " +
            "'$expr': { '$gte': [ { '$ifNull': ['$verificationAttempts', 0] }, ?1 ] } }")
    @Update("{ '$set': { 'status': 'FAILED', 'updated': ?2 } }")
    long failWhenAttemptsExhausted(String sessionKey, int maxAttempts, Instant updated);

}
