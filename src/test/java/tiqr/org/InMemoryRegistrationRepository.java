package tiqr.org;

import org.apache.commons.lang3.SerializationUtils;
import tiqr.org.model.Registration;
import tiqr.org.repo.RegistrationRepository;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mimics the atomic MongoDB semantics of the annotated repository methods. Stores copies, like a database does.
 * Keyed by userId, as there is at most one registration per user.
 */
class InMemoryRegistrationRepository implements RegistrationRepository {

    private final Map<String, Registration> registrations = new ConcurrentHashMap<>();

    @Override
    public synchronized Registration save(Registration registration) {
        registrations.put(registration.getUserId(), SerializationUtils.clone(registration));
        return registration;
    }

    @Override
    public synchronized Optional<Registration> findRegistrationByUserId(String userId) {
        return Optional.ofNullable(registrations.get(userId)).map(SerializationUtils::clone);
    }

    @Override
    public synchronized Long deleteByUserId(String userId) {
        return registrations.remove(userId) == null ? 0L : 1L;
    }

    @Override
    public synchronized void delete(Registration entity) {
        registrations.remove(entity.getUserId());
    }

    @Override
    public synchronized long compareAndSetConsecutiveFailures(String userId, int expected, int newValue, Instant blockedUntil) {
        Registration registration = registrations.get(userId);
        if (registration == null || registration.getConsecutiveFailures() != expected) {
            return 0;
        }
        registration.setConsecutiveFailures(newValue);
        registration.setBlockedUntil(blockedUntil);
        return 1;
    }

    @Override
    public synchronized long resetConsecutiveFailures(String userId) {
        Registration registration = registrations.get(userId);
        if (registration == null) {
            return 0;
        }
        registration.setConsecutiveFailures(0);
        registration.setBlockedUntil(null);
        return 1;
    }

    synchronized Registration stored(String userId) {
        return registrations.get(userId);
    }
}
