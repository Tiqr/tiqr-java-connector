package tiqr.org;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.util.StringUtils;
import tiqr.org.model.*;
import tiqr.org.push.APNSConfiguration;
import tiqr.org.push.GCMConfiguration;
import tiqr.org.push.NotificationGateway;
import tiqr.org.push.PushNotificationException;
import tiqr.org.repo.AuthenticationRepository;
import tiqr.org.repo.EnrollmentRepository;
import tiqr.org.repo.RegistrationRepository;
import tiqr.org.secure.Challenge;

import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class DefaultTiqrService implements TiqrService {

    private static final Log LOG = LogFactory.getLog(DefaultTiqrService.class);

    private final EnrollmentRepository enrollmentRepository;
    private final RegistrationRepository registrationRepository;
    private final AuthenticationRepository authenticationRepository;

    private final Service service;
    private final SecretCipher secretCipher;
    private final NotificationGateway notificationGateway;
    private final VerificationPolicy verificationPolicy;

    public DefaultTiqrService(EnrollmentRepository enrollmentRepository,
                              RegistrationRepository registrationRepository,
                              AuthenticationRepository authenticationRepository,
                              Service service,
                              String secret,
                              APNSConfiguration apnsConfiguration,
                              GCMConfiguration gcmConfiguration) {
        this(enrollmentRepository, registrationRepository, authenticationRepository, service, secret,
                apnsConfiguration, gcmConfiguration, VerificationPolicy.DEFAULT);
    }

    public DefaultTiqrService(EnrollmentRepository enrollmentRepository,
                              RegistrationRepository registrationRepository,
                              AuthenticationRepository authenticationRepository,
                              Service service,
                              String secret,
                              APNSConfiguration apnsConfiguration,
                              GCMConfiguration gcmConfiguration,
                              VerificationPolicy verificationPolicy) {
        this.enrollmentRepository = enrollmentRepository;
        this.registrationRepository = registrationRepository;
        this.authenticationRepository = authenticationRepository;
        this.service = service;
        this.secretCipher = new SecretCipher(secret);
        this.notificationGateway = new NotificationGateway(apnsConfiguration, gcmConfiguration);
        this.verificationPolicy = verificationPolicy;
    }

    @Override
    public Enrollment startEnrollment(String userID, String userDisplayName) throws TiqrException {
        Optional<Registration> registrationByUserId = registrationRepository.findRegistrationByUserId(userID);
        if (registrationByUserId.isPresent()) {
            Registration registration = registrationByUserId.get();
            if (RegistrationStatus.FINALIZED.equals(registration.getStatus())) {
                throw new TiqrException("Enrollment can not be started when there is an existing registration");
            } else {
                registrationRepository.delete(registration);
            }
        }

        enrollmentRepository.deleteByUserID(userID);

        LOG.debug("Starting enrollment for user " + userID);

        Enrollment enrollment = new Enrollment(Challenge.generateNonce(), userID, userDisplayName, EnrollmentStatus.INITIALIZED);
        return enrollmentRepository.save(enrollment);
    }

    @Override
    public MetaData getMetaData(String enrollmentKey) throws TiqrException {
        Enrollment enrollment = enrollmentRepository.findEnrollmentByKey(enrollmentKey)
                .orElseThrow(() -> new TiqrException("No metadata found with enrollmentKey: " + enrollmentKey));

        if (!enrollment.getStatus().equals(EnrollmentStatus.INITIALIZED)) {
            throw new TiqrException("Metadata can only be retrieved when the status is INITIALIZED. Current status is " + enrollment.getStatus());
        }

        String enrollmentSecret = Challenge.generateNonce();
        enrollment.setEnrollmentSecret(enrollmentSecret);
        enrollment.update(EnrollmentStatus.RETRIEVED);

        LOG.debug("Get metadata for enrollment for user " + enrollment.getUserID());

        enrollment.setRegistrationId(UUID.randomUUID().toString());
        enrollment = enrollmentRepository.save(enrollment);
        return new MetaData(Service.addEnrollmentSecret(this.service, enrollmentSecret), new Identity(enrollment));
    }

    @Override
    public Registration enrollData(Registration registration) throws TiqrException {
        Enrollment enrollment = enrollmentRepository.findEnrollmentByEnrollmentSecret(registration.getEnrollmentSecret())
                .orElseThrow(() -> new TiqrException("No enrollment found with enrollment secret: " + registration.getEnrollmentSecret()));

        if (!enrollment.getStatus().equals(EnrollmentStatus.RETRIEVED)) {
            throw new TiqrException("Enrollment can only be called when the status is RETRIEVED. Current status is " + enrollment.getStatus());
        }

        registration.setUserId(enrollment.getUserID());
        registration.setUserDisplayName(enrollment.getUserDisplayName());
        registration.setStatus(RegistrationStatus.INITIALIZED);

        registration.validateForInitialEnrollment();

        registration.setSecret(secretCipher.encrypt(registration.getSecret()));
        Instant now = Instant.now();
        registration.setCreated(now);
        registration.setUpdated(now);
        registration.setId(enrollment.getRegistrationId());
        registration.setUseRegistrationId(true);

        Registration savedRegistration = registrationRepository.save(registration);

        enrollment.update(EnrollmentStatus.PROCESSED);
        enrollmentRepository.save(enrollment);

        LOG.debug("Processed registration for " + enrollment.getUserID());

        return savedRegistration;
    }

    @Override
    public Registration finishRegistration(String userId) throws TiqrException {
        Registration registration = registrationRepository.findRegistrationByUserId(userId)
                .orElseThrow(() -> new TiqrException("No registration found for user: " + userId));
        registration.setStatus(RegistrationStatus.FINALIZED);

        LOG.debug("Finished registration for " + userId);

        return registrationRepository.save(registration);
    }

    @Override
    public Enrollment enrollmentStatus(String enrollmentKey) throws TiqrException {
        return enrollmentRepository.findEnrollmentByKey(enrollmentKey)
                .orElseThrow(() -> new TiqrException("No enrollment found for enrollmentKey: " + enrollmentKey));
    }

    @Override
    public Authentication startAuthentication(String userId, String userDisplayName, String eduIdAppBaseUrl, String serviceName, boolean sendPushNotification) throws TiqrException {
        Registration registration = registrationRepository.findRegistrationByUserId(userId)
                .orElseThrow(() -> new TiqrException("No registration found for user: " + userId));

        if (!RegistrationStatus.FINALIZED.equals(registration.getStatus())) {
            throw new TiqrException("Registration is not FINALIZED, but " + registration.getStatus());
        }

        String sessionKey = Challenge.generateSessionKey();
        String challenge = Challenge.generateQH10Challenge();
        String authenticationUrl = String.format("%s/tiqrauth/?u=%s&s=%s&q=%s&i=%s&v=%s",
                eduIdAppBaseUrl,
                encode(registration.isUseRegistrationId() ? registration.getId() : userId),
                encode(sessionKey),
                encode(challenge),
                encode(this.service.getIdentifier()),
                encode(this.service.getVersion()));

        Authentication authentication = new Authentication(
                userId,
                userDisplayName,
                sessionKey,
                challenge,
                authenticationUrl,
                AuthenticationStatus.PENDING);

        if (sendPushNotification && StringUtils.hasText(registration.getNotificationType()) &&
                StringUtils.hasText(registration.getNotificationAddress())) {
            try {
                LOG.info(String.format(
                        "Sending push notification (%s) to %s %s for user %s",
                        serviceName,
                        registration.getNotificationType(),
                        registration.getNotificationAddress(),
                        userDisplayName
                ));
                notificationGateway.push(registration, authenticationUrl, serviceName);
                authentication.setPushNotificationSend(true);
            } catch (PushNotificationException e) {
                LOG.info(e.getMessage());
            }
        }

        LOG.debug("Started authentication for " + userId);

        return authenticationRepository.save(authentication);
    }

    /*
     * The response has only 10^6 possible values. Every verification is therefore first reserved atomically, both for
     * the authentication (maxAttemptsPerAuthentication) and for the user across all authentications
     * (consecutiveFailures with an exponential block), and only then the response is verified. Concurrent requests
     * can not get more verifications than reserved.
     */
    @Override
    public void postAuthentication(AuthenticationData authenticationData) throws TiqrException {
        String sessionKey = authenticationData.getSessionKey();
        Authentication authentication = authenticationRepository.findAuthenticationBySessionKey(sessionKey)
                .orElseThrow(() -> new TiqrException("No authentication found with session key: " + sessionKey));

        if (!isVerifiable(authentication.getStatus())) {
            throw new TiqrException("Authentication can only be called when the status is PENDING or SUSPENDED. Current status is " + authentication.getStatus());
        }
        Instant now = Instant.now();
        Instant createdAfter = now.minus(verificationPolicy.authenticationTimeToLive());
        if (authentication.getCreated() == null || !authentication.getCreated().isAfter(createdAfter)) {
            throw new TiqrException("Authentication is expired for user: " + authentication.getUserID());
        }

        String userID = authentication.getUserID();
        Registration registration = registrationRepository.findRegistrationByUserId(userID)
                .orElseThrow(() -> new TiqrException("No authentication found user: " + userID));

        // The Tiqr app posts the identity of the registration, which must belong to the authentication
        String postedUserId = authenticationData.getUserId();
        if (StringUtils.hasText(postedUserId) && !postedUserId.equals(registration.getId()) && !postedUserId.equals(userID)) {
            throw new TiqrException(String.format("Posted userId %s does not match the authentication of user %s", postedUserId, userID));
        }

        Instant blockedUntil = registration.getBlockedUntil();
        if (blockedUntil != null && blockedUntil.isAfter(now)) {
            throw new TiqrBlockedException("Authentication is blocked for user: " + userID, blockedUntil);
        }

        int maxAttempts = verificationPolicy.maxAttemptsPerAuthentication();
        if (authenticationRepository.reserveVerificationAttempt(sessionKey, maxAttempts, createdAfter) == 0) {
            authenticationRepository.failWhenAttemptsExhausted(sessionKey, maxAttempts, now);
            throw new TiqrException("No verification attempts left for the authentication of user: " + userID);
        }

        // Count the verification as a failure in advance; a successful verification resets it
        int consecutiveFailures = registration.getConsecutiveFailures();
        int newConsecutiveFailures = consecutiveFailures + 1;
        Duration blockDuration = verificationPolicy.blockDuration(newConsecutiveFailures);
        Instant newBlockedUntil = blockDuration.isZero() ? null : now.plus(blockDuration);
        if (registrationRepository.compareAndSetConsecutiveFailures(userID, consecutiveFailures, newConsecutiveFailures, newBlockedUntil) == 0) {
            throw new TiqrException("Concurrent authentication verification for user: " + userID);
        }

        String decryptedSecret = secretCipher.decrypt(registration.getSecret());
        try {
            Challenge.verifyOcra(decryptedSecret, authentication.getChallenge(), authentication.getSessionKey(), authenticationData.getResponse());
        } catch (RuntimeException e) {
            authenticationRepository.failWhenAttemptsExhausted(sessionKey, maxAttempts, Instant.now());
            LOG.info(String.format("Incorrect tiqr response for user %s, consecutive failures %s",
                    userID, newConsecutiveFailures));
            throw new TiqrException("User used an incorrect tiqr response");
        }

        if (authenticationRepository.updateVerifiableStatus(sessionKey, AuthenticationStatus.SUCCESS.name(), Instant.now()) == 0) {
            throw new TiqrException("Authentication is no longer verifiable for user: " + userID);
        }

        String notificationAddress = authenticationData.getNotificationAddress();
        if (StringUtils.hasText(notificationAddress) && !notificationAddress.equals(registration.getNotificationAddress())) {
            registration.setNotificationAddress(notificationAddress);
        }
        registration.setConsecutiveFailures(0);
        registration.setBlockedUntil(null);
        registration.setUpdated(Instant.now());
        registrationRepository.save(registration);

        LOG.debug("Finished authentication for " + userID);
    }

    @Override
    public Optional<Instant> blockedUntil(String userId) {
        return registrationRepository.findRegistrationByUserId(userId)
                .map(Registration::getBlockedUntil)
                .filter(blockedUntil -> blockedUntil.isAfter(Instant.now()));
    }

    @Override
    public void resetBlock(String userId) {
        registrationRepository.resetConsecutiveFailures(userId);
    }

    private boolean isVerifiable(AuthenticationStatus status) {
        return List.of(AuthenticationStatus.PENDING, AuthenticationStatus.SUSPENDED).contains(status);
    }

    @Override
    public Authentication authenticationStatus(String sessionKey) throws TiqrException {
        return authenticationRepository.findAuthenticationBySessionKey(sessionKey)
                .orElseThrow(() -> new TiqrException("No authentication found with session key: " + sessionKey));
    }

    @Override
    public Authentication suspendAuthentication(String sessionKey) throws TiqrException {
        Authentication authentication = authenticationRepository.findAuthenticationBySessionKey(sessionKey)
                .orElseThrow(() -> new TiqrException("No authentication found with session key: " + sessionKey));
        // Atomic update, a save would overwrite the verificationAttempts with a stale value
        if (authenticationRepository.updateVerifiableStatus(sessionKey, AuthenticationStatus.SUSPENDED.name(), Instant.now()) == 1) {
            authentication.update(AuthenticationStatus.SUSPENDED);
        }
        return authentication;
    }

    private String encode(String s) {
        return URLEncoder.encode(s, Charset.defaultCharset());
    }

}
