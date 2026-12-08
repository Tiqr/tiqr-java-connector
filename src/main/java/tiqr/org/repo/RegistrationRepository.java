package tiqr.org.repo;

import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.Update;
import tiqr.org.model.Registration;

import java.time.Instant;
import java.util.Optional;

/**
 * The atomic update methods are declared with Spring Data MongoDB annotations, so a Spring Data repository
 * extending this interface implements them. Other implementations must implement them atomically.
 */
public interface RegistrationRepository {

    Registration save(Registration registration);

    Optional<Registration> findRegistrationByUserId(String userId);

    Long deleteByUserId(String userId);

    void delete(Registration entity);

    /**
     * Atomically compare-and-set the consecutive failures of the registration of the user. A missing
     * consecutiveFailures is treated as 0.
     *
     * @return 1 if the expected value matched and the values were updated, 0 otherwise
     */
    @Query("{ 'userId': ?0, '$expr': { '$eq': [ { '$ifNull': ['$consecutiveFailures', 0] }, ?1 ] } }")
    @Update("{ '$set': { 'consecutiveFailures': ?2, 'blockedUntil': ?3 } }")
    long compareAndSetConsecutiveFailures(String userId, int expected, int newValue, Instant blockedUntil);

    /**
     * Reset the consecutive failures and block of the registration of the user, e.g. after the user proved
     * their identity with another strong authentication method.
     *
     * @return the number of updated registrations
     */
    @Query("{ 'userId': ?0 }")
    @Update("{ '$set': { 'consecutiveFailures': 0, 'blockedUntil': null } }")
    long resetConsecutiveFailures(String userId);
}
