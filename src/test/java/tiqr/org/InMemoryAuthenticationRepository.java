package tiqr.org;

import org.apache.commons.lang3.SerializationUtils;
import tiqr.org.model.Authentication;
import tiqr.org.model.AuthenticationStatus;
import tiqr.org.repo.AuthenticationRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mimics the atomic MongoDB semantics of the annotated repository methods. Stores copies, like a database does.
 */
class InMemoryAuthenticationRepository implements AuthenticationRepository {

    private final Map<String, Authentication> authentications = new ConcurrentHashMap<>();

    @Override
    public synchronized Authentication save(Authentication authentication) {
        authentications.put(authentication.getSessionKey(), SerializationUtils.clone(authentication));
        return authentication;
    }

    @Override
    public synchronized Optional<Authentication> findAuthenticationBySessionKey(String sessionKey) {
        return Optional.ofNullable(authentications.get(sessionKey)).map(SerializationUtils::clone);
    }

    @Override
    public synchronized long reserveVerificationAttempt(String sessionKey, int maxAttempts, Instant createdAfter) {
        Authentication authentication = authentications.get(sessionKey);
        if (authentication == null || !isVerifiable(authentication) || !authentication.getCreated().isAfter(createdAfter)
                || authentication.getVerificationAttempts() >= maxAttempts) {
            return 0;
        }
        authentication.setVerificationAttempts(authentication.getVerificationAttempts() + 1);
        return 1;
    }

    @Override
    public synchronized long updateVerifiableStatus(String sessionKey, String status, Instant updated) {
        Authentication authentication = authentications.get(sessionKey);
        if (authentication == null || !isVerifiable(authentication)) {
            return 0;
        }
        authentication.setStatus(AuthenticationStatus.valueOf(status));
        authentication.setUpdated(updated);
        return 1;
    }

    @Override
    public synchronized long failWhenAttemptsExhausted(String sessionKey, int maxAttempts, Instant updated) {
        Authentication authentication = authentications.get(sessionKey);
        if (authentication == null || !isVerifiable(authentication) || authentication.getVerificationAttempts() < maxAttempts) {
            return 0;
        }
        authentication.setStatus(AuthenticationStatus.FAILED);
        authentication.setUpdated(updated);
        return 1;
    }

    /**
     * Direct access to the stored instance for test manipulation
     */
    synchronized Authentication stored(String sessionKey) {
        return authentications.get(sessionKey);
    }

    private boolean isVerifiable(Authentication authentication) {
        return List.of(AuthenticationStatus.PENDING, AuthenticationStatus.SUSPENDED).contains(authentication.getStatus());
    }
}
