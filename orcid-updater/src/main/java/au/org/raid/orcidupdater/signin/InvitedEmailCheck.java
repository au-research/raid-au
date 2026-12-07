package au.org.raid.orcidupdater.signin;

import au.org.raid.orcidupdater.crypto.EmailHasher;
import au.org.raid.orcidupdater.signin.OrcidEmailReader.EmailReadException;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.util.List;

/**
 * Decides whether a researcher who signed in as a different iD from the one the minter typed is
 * the person the invitation was sent to: the invited address must be a verified address on their
 * ORCID record. Only fingerprints are compared; no address is stored or logged.
 */
@Slf4j
@Component
public class InvitedEmailCheck {
    static final String METRIC = "orcid.updater.signin.email.checks";

    public enum Outcome {
        /** A verified address on the record is the invited one. */
        MATCHED,
        /** The record shows verified addresses, none of them the invited one. */
        NOT_MATCHED,
        /** The record shows no verified address: private, unverified, or none. */
        NO_VISIBLE_EMAIL,
        /** The sign-in has no invited fingerprint to compare. */
        NO_INVITED_EMAIL,
        /** ORCID could not be asked. */
        READ_FAILED;

        public boolean confirmed() {
            return this == MATCHED;
        }
    }

    private final OrcidEmailReader emailReader;
    private final EmailHasher emailHasher;
    private final MeterRegistry meterRegistry;

    public InvitedEmailCheck(final OrcidEmailReader emailReader, final EmailHasher emailHasher,
                             final MeterRegistry meterRegistry) {
        this.emailReader = emailReader;
        this.emailHasher = emailHasher;
        this.meterRegistry = meterRegistry;
        // registered at zero so alert rules and dashboards have a series before the first sign-in
        for (final var outcome : Outcome.values()) {
            meterRegistry.counter(METRIC, "outcome", outcome.name());
        }
    }

    public Outcome check(final byte[] invitedEmailHash, final String orcidId, final String accessToken) {
        final var outcome = compare(invitedEmailHash, orcidId, accessToken);
        meterRegistry.counter(METRIC, "outcome", outcome.name()).increment();
        return outcome;
    }

    private Outcome compare(final byte[] invitedEmailHash, final String orcidId, final String accessToken) {
        if (invitedEmailHash == null) {
            return Outcome.NO_INVITED_EMAIL;
        }
        final List<String> emails;
        try {
            emails = emailReader.verifiedEmails(orcidId, accessToken);
        } catch (final EmailReadException e) {
            log.warn("Could not read the signed-in researcher's email addresses: {}", e.getMessage());
            return Outcome.READ_FAILED;
        }
        if (emails.isEmpty()) {
            return Outcome.NO_VISIBLE_EMAIL;
        }
        for (final var email : emails) {
            if (MessageDigest.isEqual(emailHasher.hash(email), invitedEmailHash)) {
                return Outcome.MATCHED;
            }
        }
        return Outcome.NOT_MATCHED;
    }
}
