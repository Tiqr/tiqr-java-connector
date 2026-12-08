package tiqr.org;

import tiqr.org.model.*;

import java.time.Instant;
import java.util.Optional;

public interface TiqrService {
    /**
     * Start an enrollment. The enrollment will be persisted in order to check the status.
     *
     * @param userID the unique identifier of the User
     * @param userDisplayName displayName of the User
     * @return new Enrollment
     */
    Enrollment startEnrollment(String userID, String userDisplayName) throws TiqrException;

    /**
     * Retrieve the MetaData
     * @param enrollmentKey the unique key of the enrollment
     * @return the MetaData for the Tiqr app
     */
    MetaData getMetaData(String enrollmentKey) throws TiqrException;

    /**
     * Finish the enrollment
     * @param registration the form data from the Tiqr app
     * @return The updated Registration
     */
    Registration enrollData(Registration registration) throws TiqrException;

    /**
     * Finalize the registration after the User has provided a recovery method.
     * @param userId the unique identifier of the User
     * @return the finalized Registration
     */
    Registration finishRegistration(String userId) throws TiqrException;

    /**
     * Method to poll the status of the enrollment
     * @param enrollmentKey the unique key of the enrollment
     * @return the enrollment
     */
    Enrollment enrollmentStatus(String enrollmentKey) throws TiqrException;

    /**
     * Start an authentication
     * @param userId the unique identifier of the User
     * @param userDisplayName displayName of the User
     * @param eduIdAppBaseUrl the base URL of the eduID / Tiqr App
     * @param serviceName the name of the service where the user is logging in
     * @param sendPushNotification indicator if we send push notifications
     * @return New Authentication
     */
    Authentication startAuthentication(String userId, String userDisplayName, String eduIdAppBaseUrl, String serviceName, boolean sendPushNotification) throws TiqrException;

    /**
     * Finish an authentication. The number of verifications is limited per authentication and per user, see
     * {@link VerificationPolicy}.
     * @param authenticationData form data posted by the Tiqr app or a manual response
     * @throws TiqrBlockedException when the user is temporarily blocked after too many consecutive failures
     * @throws TiqrException when the authentication can not be verified or the response is incorrect
     */
    void postAuthentication(AuthenticationData authenticationData) throws TiqrException;

    /**
     * @param userId the unique identifier of the User
     * @return the moment until which the user is blocked for authentication verifications, empty if not blocked
     */
    Optional<Instant> blockedUntil(String userId);

    /**
     * Reset the consecutive failures and block of the user, e.g. after the user proved their identity with
     * another strong authentication method.
     * @param userId the unique identifier of the User
     */
    void resetBlock(String userId);

    /**
     * Method to poll the status of the authentication
     * @param sessionKey the unique key of the authentication
     * @return the authentication
     */
    Authentication authenticationStatus(String sessionKey) throws TiqrException;

    /**
     * Mark the authentication as suspended
     * @param sessionKey the unique key of the authentication
     * @return the authentication
     */
    Authentication suspendAuthentication(String sessionKey) throws TiqrException;
}
