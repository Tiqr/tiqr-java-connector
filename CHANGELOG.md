# Change Log

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](http://keepachangelog.com/)
and this project adheres to [Semantic Versioning](http://semver.org/).

## [4.0.0]

Security: the tiqr response (6 digits) could be guessed without limit. Every verification is now reserved
atomically before the response is checked.

- Maximum number of verifications per authentication (default 3), after which the authentication is `FAILED`
- Consecutive failures per user across all authentications, with an exponentially growing block (default: 3 free
  failures, then 1 minute doubling up to 24 hours). `TiqrBlockedException` exposes the end of the block
- Permanent block after 100 consecutive failures (NIST SP 800-63B), lifted by `TiqrService#resetBlock` or a new
  registration
- Authentications can only be verified within a time to live (default 15 minutes, matching the polling timeout of
  existing GUI's, so the library is a drop-in replacement)
- The `userId` posted by the Tiqr app must belong to the authentication
- Configurable with `VerificationPolicy`, passed to the new `DefaultTiqrService` constructor
- New `TiqrService#blockedUntil` and `TiqrService#resetBlock`
- Breaking: new atomic methods on `AuthenticationRepository` and `RegistrationRepository`, declared with Spring Data
  MongoDB `@Query` / `@Update`. Non Spring Data implementations must implement them atomically
- Breaking: new `AuthenticationStatus#FAILED`; new fields `Authentication#verificationAttempts`,
  `Registration#consecutiveFailures` and `Registration#blockedUntil`
- `suspendAuthentication` only changes the status of a PENDING or SUSPENDED authentication
- An incorrect response throws a `TiqrException` instead of an `IllegalArgumentException`

## [3.1.0]

- Add InterruptionLevel.TIME_SENSITIVE to APN message

## [3.0.0]

- Upped dependencies
- Adds serviceName parameter to be used in push notifications
- Updates log statement to include serviceName

## [2.0.3]

- Log sending push notification
- Name change: useRegistrationId
- Use java21
- Upgraded spring to 5.3.32
- Upped dependencies
- Remove unfinished registrations when starting new registration.
- Enrollments can not be started for existing registrations
- Always update the registration with the last updated timestamp
- Do not log stacktrace for PushNotificationException
- Set updated when suspending authentication
- fixed tiqr-java-connector uses insecure ECB cipher mode
- Use NativePRNGNonBlocking secureRandom
- Trow exception if lookups fail or authentications or registrations
- Show QR-code if Apple Push Notification is not accepted

## [0.2.9]

If lookups fail or authentications or registrations have an invalid status,
then throw TiqrException

## [0.2.8]

If Apple Push Notification is rejected, throw error (to force the display of
QR code in the client)

## [0.2.7]

Log rejection for Apple Push Notifications

## [0.2.6]

First release
