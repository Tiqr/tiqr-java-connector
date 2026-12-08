package tiqr.org;

import org.junit.jupiter.api.Test;
import org.springframework.web.util.UriComponentsBuilder;
import tiqr.org.model.*;
import tiqr.org.push.APNSConfiguration;
import tiqr.org.push.GCMConfiguration;
import tiqr.org.repo.EnrollmentRepository;
import tiqr.org.secure.Challenge;
import tiqr.org.secure.OCRA;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;


class TiqrServiceTest {

    private final EnrollmentRepository enrollmentRepository = mock(EnrollmentRepository.class);
    private final InMemoryRegistrationRepository registrationRepository = new InMemoryRegistrationRepository();
    private final InMemoryAuthenticationRepository authenticationRepository = new InMemoryAuthenticationRepository();

    private final String sharedSecret = Challenge.generateNonce();

    private final DefaultTiqrService tiqrService = tiqrService(VerificationPolicy.DEFAULT);

    private DefaultTiqrService tiqrService(VerificationPolicy verificationPolicy) {
        return new DefaultTiqrService(
            enrollmentRepository,
            registrationRepository,
            authenticationRepository,
            new Service(
                    "test",
                    "test",
                    "1.0",
                    "http://localhost/logo",
                    "http://localhost/info",
                    "http://localhost/authention",
                    true,
                    "http://localhost/enroll"
            ),
            "secret",
            new APNSConfiguration(
                    "localhost",
                    8099,
                    "classpath:/token-auth-private-key.p8",
                    "classpath:/ca.pem",
                    "topic",
                    "teamId",
                    "keyId"),
            new GCMConfiguration(
                    "classpath:/test-firebase-adminsdk.json",
                    UUID.randomUUID().toString()),
            verificationPolicy);
    }

    @Test
    void enrollmentScenario() throws TiqrException {
        when(enrollmentRepository.save(any(Enrollment.class))).thenAnswer(i -> i.getArguments()[0]);
        String userId = "user-id";
        Enrollment enrollment = tiqrService.startEnrollment(userId, "John Doe");

        assertEquals(EnrollmentStatus.INITIALIZED, enrollment.getStatus());
        assertNotNull(enrollment.getKey());

        when(enrollmentRepository.findEnrollmentByKey(enrollment.getKey())).thenReturn(Optional.of(enrollment));
        MetaData metaData = tiqrService.getMetaData(enrollment.getKey());
        String enrollmentSecret = UriComponentsBuilder.fromUriString(metaData.getService().getEnrollmentUrl()).build()
                .getQueryParams()
                .getFirst("enrollment_secret");
        assertNotNull(enrollmentSecret);

        assertEquals(EnrollmentStatus.RETRIEVED, tiqrService.enrollmentStatus(enrollment.getKey()).getStatus());
        assertEquals(metaData.getIdentity().getIdentifier(), enrollment.getRegistrationId());

        when(enrollmentRepository.save(any(Enrollment.class))).thenAnswer(i -> i.getArguments()[0]);
        when(enrollmentRepository.findEnrollmentByEnrollmentSecret(enrollmentSecret)).thenReturn(Optional.of(enrollment));

        Registration registration = getRegistration(enrollmentSecret);
        Registration result = tiqrService.enrollData(registration);
        assertEquals(metaData.getIdentity().getIdentifier(), registration.getId());

        SecretCipher cipher = new SecretCipher("secret");
        assertEquals(result.getSecret(), cipher.encrypt(sharedSecret));

        assertThrows(TiqrException.class, () ->
                tiqrService.startAuthentication(userId, "John Doe", "https://eduid.nl/tiqrauth", "testServiceName", false));

        tiqrService.finishRegistration(userId);
        assertEquals(RegistrationStatus.FINALIZED, registrationRepository.stored(userId).getStatus());

        Authentication authentication = tiqrService.startAuthentication(userId, "John Doe", "https://eduid.nl/tiqrauth", "testServiceName", false);

        assertEquals(AuthenticationStatus.PENDING, tiqrService.authenticationStatus(authentication.getSessionKey()).getStatus());

        AuthenticationData authenticationData = new AuthenticationData(
                authentication.getSessionKey(),
                userId,
                OCRA.generateOCRA(sharedSecret, authentication.getChallenge(), authentication.getSessionKey()),
                "nl",
                "login",
                "APNS",
                "01234567890"
        );
        tiqrService.postAuthentication(authenticationData);
        assertEquals(AuthenticationStatus.SUCCESS, tiqrService.authenticationStatus(authentication.getSessionKey()).getStatus());

        assertEquals("01234567890", registrationRepository.stored(userId).getNotificationAddress());

        //Mimic the scenario where the user manually enters the TOTP code
        authenticationRepository.stored(authentication.getSessionKey()).setStatus(AuthenticationStatus.PENDING);
        tiqrService.postAuthentication(new AuthenticationData(authenticationData.getSessionKey(), authenticationData.getResponse()));
        assertEquals(AuthenticationStatus.SUCCESS, tiqrService.authenticationStatus(authentication.getSessionKey()).getStatus());
    }

    @Test
    void ensureInitializedStatus() {
        Enrollment enrollment = new Enrollment("key", "user-id", "display-name", EnrollmentStatus.RETRIEVED);
        when(enrollmentRepository.findEnrollmentByKey(enrollment.getKey())).thenReturn(Optional.of(enrollment));

        assertThrows(TiqrException.class, () -> tiqrService.getMetaData(enrollment.getKey()));
    }

    @Test
    void ensureRegistrationIsValid() {
        Registration registration = new Registration();
        Enrollment enrollment = new Enrollment("key", "user-id", "display-name", EnrollmentStatus.RETRIEVED);
        when(enrollmentRepository.findEnrollmentByEnrollmentSecret(registration.getEnrollmentSecret())).thenReturn(Optional.of(enrollment));

        assertThrows(IllegalArgumentException.class, () -> tiqrService.enrollData(registration));
    }

    @Test
    void ensureRetrievedStatus() {
        Enrollment enrollment = new Enrollment("key", "user-id", "display-name", EnrollmentStatus.PROCESSED);
        when(enrollmentRepository.findEnrollmentByEnrollmentSecret(enrollment.getEnrollmentSecret())).thenReturn(Optional.of(enrollment));

        Registration registration = getRegistration(enrollment.getEnrollmentSecret());
        assertThrows(TiqrException.class, () -> tiqrService.enrollData(registration));
    }

    @Test
    void ensurePendingStatus() {
        Authentication authentication = new Authentication(
                "user-id",
                "John Doe",
                Challenge.generateSessionKey(),
                Challenge.generateQH10Challenge(),
                "https://eduid.nl/tiqrauth",
                AuthenticationStatus.SUCCESS);
        authenticationRepository.save(authentication);

        assertThrows(TiqrException.class, () -> tiqrService.postAuthentication(
                new AuthenticationData(
                        authentication.getSessionKey(),
                        "N/A",
                        authentication.getChallenge(),
                        "en",
                        "login",
                        "APNS",
                        "notificationAddress")));
    }

    @Test
    void suspendAuthentication() throws TiqrException {
        String sessionKey = Challenge.generateSessionKey();
        Authentication authentication = new Authentication(
                "user-id",
                "John Doe",
                sessionKey,
                Challenge.generateQH10Challenge(),
                "https://eduid.nl/tiqrauth",
                AuthenticationStatus.PENDING);
        authenticationRepository.save(authentication);
        authentication = tiqrService.suspendAuthentication(sessionKey);
        assertEquals(AuthenticationStatus.SUSPENDED, authentication.getStatus());
        assertEquals(AuthenticationStatus.SUSPENDED, tiqrService.authenticationStatus(sessionKey).getStatus());
    }

    @Test
    void enrollmentScenarioExistingRegistration() {
        String userId = "user-id";
        Registration registration = new Registration();
        registration.setUserId(userId);
        registration.setStatus(RegistrationStatus.FINALIZED);
        registrationRepository.save(registration);
        assertThrows(TiqrException.class, () -> tiqrService.startEnrollment(userId, "John Doe"));
    }

    @Test
    void enrollmentScenarioExistingInitializedRegistration() throws TiqrException {
        String userId = "user-id";
        Registration registration = new Registration();
        registration.setUserId(userId);
        registration.setStatus(RegistrationStatus.INITIALIZED);
        registrationRepository.save(registration);
        when(enrollmentRepository.save(any(Enrollment.class))).thenAnswer(i -> i.getArguments()[0]);
        Enrollment enrollment = tiqrService.startEnrollment(userId, "John Doe");

        assertEquals(EnrollmentStatus.INITIALIZED, enrollment.getStatus());
        assertNotNull(enrollment.getKey());

    }

    @Test
    void maxAttemptsPerAuthentication() throws TiqrException {
        String userId = finalizedRegistration();
        Authentication authentication = startAuthentication(tiqrService, userId);
        String sessionKey = authentication.getSessionKey();

        for (int i = 0; i < 3; i++) {
            assertThrows(TiqrException.class, () -> tiqrService.postAuthentication(new AuthenticationData(sessionKey, wrongResponse(authentication))));
        }
        assertEquals(AuthenticationStatus.FAILED, tiqrService.authenticationStatus(sessionKey).getStatus());
        assertEquals(3, authenticationRepository.stored(sessionKey).getVerificationAttempts());

        //Even the correct response is rejected for a FAILED authentication
        assertThrows(TiqrException.class, () -> tiqrService.postAuthentication(new AuthenticationData(sessionKey, correctResponse(authentication))));
        assertEquals(AuthenticationStatus.FAILED, tiqrService.authenticationStatus(sessionKey).getStatus());

        //A new authentication succeeds, the free consecutive failures are not exceeded
        Authentication newAuthentication = startAuthentication(tiqrService, userId);
        tiqrService.postAuthentication(new AuthenticationData(newAuthentication.getSessionKey(), correctResponse(newAuthentication)));
        assertEquals(AuthenticationStatus.SUCCESS, tiqrService.authenticationStatus(newAuthentication.getSessionKey()).getStatus());
        assertEquals(0, registrationRepository.stored(userId).getConsecutiveFailures());
    }

    @Test
    void blockAfterConsecutiveFailuresAcrossAuthentications() throws TiqrException {
        DefaultTiqrService service = tiqrService(new VerificationPolicy(
                3, Duration.ofMinutes(5), 2, Duration.ofMinutes(1), Duration.ofHours(24), 100));
        String userId = finalizedRegistration();

        //Every failure on a new authentication, like an attacker would do
        for (int i = 0; i < 3; i++) {
            Authentication authentication = startAuthentication(service, userId);
            assertThrows(TiqrException.class, () -> service.postAuthentication(new AuthenticationData(authentication.getSessionKey(), wrongResponse(authentication))));
        }
        Registration registration = registrationRepository.stored(userId);
        assertEquals(3, registration.getConsecutiveFailures());
        assertTrue(registration.getBlockedUntil().isAfter(Instant.now().plusSeconds(50)));
        assertTrue(service.blockedUntil(userId).isPresent());

        //Blocked, so even the correct response is rejected without using an attempt
        Authentication authentication = startAuthentication(service, userId);
        TiqrBlockedException e = assertThrows(TiqrBlockedException.class, () ->
                service.postAuthentication(new AuthenticationData(authentication.getSessionKey(), correctResponse(authentication))));
        assertEquals(registration.getBlockedUntil(), e.getBlockedUntil());
        assertEquals(0, authenticationRepository.stored(authentication.getSessionKey()).getVerificationAttempts());
        assertEquals(3, registrationRepository.stored(userId).getConsecutiveFailures());

        //After the block a failure doubles the block
        registrationRepository.stored(userId).setBlockedUntil(Instant.now().minusSeconds(1));
        assertThrows(TiqrException.class, () -> service.postAuthentication(new AuthenticationData(authentication.getSessionKey(), wrongResponse(authentication))));
        assertTrue(registrationRepository.stored(userId).getBlockedUntil().isAfter(Instant.now().plusSeconds(110)));

        //After the block the correct response resets everything
        registrationRepository.stored(userId).setBlockedUntil(Instant.now().minusSeconds(1));
        service.postAuthentication(new AuthenticationData(authentication.getSessionKey(), correctResponse(authentication)));
        assertEquals(AuthenticationStatus.SUCCESS, service.authenticationStatus(authentication.getSessionKey()).getStatus());
        assertEquals(0, registrationRepository.stored(userId).getConsecutiveFailures());
        assertNull(registrationRepository.stored(userId).getBlockedUntil());
        assertTrue(service.blockedUntil(userId).isEmpty());
    }

    @Test
    void resetBlock() throws TiqrException {
        String userId = finalizedRegistration();
        Registration registration = registrationRepository.stored(userId);
        registration.setConsecutiveFailures(10);
        registration.setBlockedUntil(Instant.now().plus(Duration.ofHours(1)));
        assertTrue(tiqrService.blockedUntil(userId).isPresent());

        tiqrService.resetBlock(userId);

        assertTrue(tiqrService.blockedUntil(userId).isEmpty());
        assertEquals(0, registrationRepository.stored(userId).getConsecutiveFailures());
    }

    @Test
    void expiredAuthentication() throws TiqrException {
        String userId = finalizedRegistration();
        Authentication authentication = startAuthentication(tiqrService, userId);
        authenticationRepository.stored(authentication.getSessionKey()).setCreated(Instant.now().minus(Duration.ofMinutes(16)));

        assertThrows(TiqrException.class, () -> tiqrService.postAuthentication(
                new AuthenticationData(authentication.getSessionKey(), correctResponse(authentication))));
        assertEquals(AuthenticationStatus.PENDING, tiqrService.authenticationStatus(authentication.getSessionKey()).getStatus());
        assertEquals(0, authenticationRepository.stored(authentication.getSessionKey()).getVerificationAttempts());
    }

    @Test
    void postedUserIdMustMatchAuthentication() throws TiqrException {
        String userId = finalizedRegistration();
        Authentication authentication = startAuthentication(tiqrService, userId);
        AuthenticationData authenticationData = new AuthenticationData(authentication.getSessionKey(), "attacker-registration-id",
                correctResponse(authentication), "en", "login", null, null);

        assertThrows(TiqrException.class, () -> tiqrService.postAuthentication(authenticationData));
        assertEquals(AuthenticationStatus.PENDING, tiqrService.authenticationStatus(authentication.getSessionKey()).getStatus());

        //Both the registration id and the user id are accepted
        authenticationData.setUserId(registrationRepository.stored(userId).getId());
        tiqrService.postAuthentication(authenticationData);
        assertEquals(AuthenticationStatus.SUCCESS, tiqrService.authenticationStatus(authentication.getSessionKey()).getStatus());
    }

    @Test
    void suspendedAuthenticationCanBeRetriedWithinAttempts() throws TiqrException {
        String userId = finalizedRegistration();
        Authentication authentication = startAuthentication(tiqrService, userId);
        String sessionKey = authentication.getSessionKey();

        assertThrows(TiqrException.class, () -> tiqrService.postAuthentication(new AuthenticationData(sessionKey, wrongResponse(authentication))));
        tiqrService.suspendAuthentication(sessionKey);
        assertEquals(AuthenticationStatus.SUSPENDED, tiqrService.authenticationStatus(sessionKey).getStatus());

        tiqrService.postAuthentication(new AuthenticationData(sessionKey, correctResponse(authentication)));
        assertEquals(AuthenticationStatus.SUCCESS, tiqrService.authenticationStatus(sessionKey).getStatus());
    }

    @Test
    void suspendDoesNotResetVerificationAttempts() throws TiqrException {
        String userId = finalizedRegistration();
        Authentication authentication = startAuthentication(tiqrService, userId);
        String sessionKey = authentication.getSessionKey();
        for (int i = 0; i < 2; i++) {
            assertThrows(TiqrException.class, () -> tiqrService.postAuthentication(new AuthenticationData(sessionKey, wrongResponse(authentication))));
            tiqrService.suspendAuthentication(sessionKey);
        }
        assertEquals(2, authenticationRepository.stored(sessionKey).getVerificationAttempts());
    }

    @Test
    void concurrentVerificationsAreLimited() throws Exception {
        DefaultTiqrService service = tiqrService(new VerificationPolicy(
                3, Duration.ofMinutes(5), 1000, Duration.ofMinutes(1), Duration.ofHours(24), 2000));
        String userId = finalizedRegistration();
        Authentication authentication = startAuthentication(service, userId);
        String sessionKey = authentication.getSessionKey();
        String wrongResponse = wrongResponse(authentication);

        int threads = 50;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Callable<Boolean> task = () -> {
                start.await();
                try {
                    service.postAuthentication(new AuthenticationData(sessionKey, wrongResponse));
                    return true;
                } catch (TiqrException e) {
                    return false;
                }
            };
            futures.add(executor.submit(task));
        }
        start.countDown();
        for (Future<Boolean> future : futures) {
            assertFalse(future.get());
        }
        executor.shutdown();

        assertEquals(3, authenticationRepository.stored(sessionKey).getVerificationAttempts());
        assertTrue(registrationRepository.stored(userId).getConsecutiveFailures() <= 3);
        assertEquals(AuthenticationStatus.FAILED, service.authenticationStatus(sessionKey).getStatus());
    }

    @Test
    void blockDuration() {
        VerificationPolicy policy = VerificationPolicy.DEFAULT;
        assertEquals(Duration.ZERO, policy.blockDuration(1));
        assertEquals(Duration.ZERO, policy.blockDuration(3));
        assertEquals(Duration.ofMinutes(1), policy.blockDuration(4));
        assertEquals(Duration.ofMinutes(2), policy.blockDuration(5));
        assertEquals(Duration.ofMinutes(1024), policy.blockDuration(14));
        assertEquals(Duration.ofHours(24), policy.blockDuration(15));
        assertEquals(Duration.ofHours(24), policy.blockDuration(99));
        assertEquals(VerificationPolicy.PERMANENT_BLOCK, policy.blockDuration(100));
        assertEquals(VerificationPolicy.PERMANENT_BLOCK, policy.blockDuration(Integer.MAX_VALUE));
        assertEquals(Duration.ofMinutes(15), policy.authenticationTimeToLive());
    }

    @Test
    void invalidMaxConsecutiveFailures() {
        assertThrows(IllegalArgumentException.class, () -> new VerificationPolicy(
                3, Duration.ofMinutes(5), 3, Duration.ofMinutes(1), Duration.ofHours(24), 3));
    }

    @Test
    void permanentBlockAfterMaxConsecutiveFailures() throws TiqrException {
        DefaultTiqrService service = tiqrService(new VerificationPolicy(
                3, Duration.ofMinutes(5), 1, Duration.ofMinutes(1), Duration.ofHours(24), 2));
        String userId = finalizedRegistration();

        Authentication first = startAuthentication(service, userId);
        assertThrows(TiqrException.class, () -> service.postAuthentication(new AuthenticationData(first.getSessionKey(), wrongResponse(first))));
        //The second failure reaches maxConsecutiveFailures
        registrationRepository.stored(userId).setBlockedUntil(null);
        assertThrows(TiqrException.class, () -> service.postAuthentication(new AuthenticationData(first.getSessionKey(), wrongResponse(first))));
        Instant blockedUntil = registrationRepository.stored(userId).getBlockedUntil();
        assertTrue(blockedUntil.isAfter(Instant.now().plus(Duration.ofDays(365L * 99))));

        //Permanently blocked, the correct response does not change that and does not use an attempt
        Authentication second = startAuthentication(service, userId);
        assertThrows(TiqrBlockedException.class, () -> service.postAuthentication(new AuthenticationData(second.getSessionKey(), correctResponse(second))));
        assertEquals(2, registrationRepository.stored(userId).getConsecutiveFailures());
        assertEquals(0, authenticationRepository.stored(second.getSessionKey()).getVerificationAttempts());

        //Only a reset lifts the block
        service.resetBlock(userId);
        service.postAuthentication(new AuthenticationData(second.getSessionKey(), correctResponse(second)));
        assertEquals(AuthenticationStatus.SUCCESS, service.authenticationStatus(second.getSessionKey()).getStatus());
    }

    private String finalizedRegistration() {
        String userId = UUID.randomUUID().toString();
        Registration registration = getRegistration("enrollment-secret");
        registration.setId(UUID.randomUUID().toString());
        registration.setUserId(userId);
        registration.setSecret(new SecretCipher("secret").encrypt(sharedSecret));
        registration.setStatus(RegistrationStatus.FINALIZED);
        registration.setUseRegistrationId(true);
        registrationRepository.save(registration);
        return userId;
    }

    private Authentication startAuthentication(DefaultTiqrService service, String userId) throws TiqrException {
        return service.startAuthentication(userId, "John Doe", "https://eduid.nl/tiqrauth", "testServiceName", false);
    }

    private String correctResponse(Authentication authentication) {
        return OCRA.generateOCRA(sharedSecret, authentication.getChallenge(), authentication.getSessionKey());
    }

    private String wrongResponse(Authentication authentication) {
        String correct = correctResponse(authentication);
        return String.format("%06d", (Integer.parseInt(correct) + 1) % 1_000_000);
    }

    private Registration getRegistration(String enrollmentSecret) {
        Registration registration = new Registration();
        registration.setUserId("user-id");
        registration.setSecret(sharedSecret);
        registration.setEnrollmentSecret(enrollmentSecret);
        registration.setLanguage("en");
        registration.setNotificationType("APNS");
        registration.setNotificationAddress("1234567890");
        registration.setOperation("register");
        return registration;
    }


}
