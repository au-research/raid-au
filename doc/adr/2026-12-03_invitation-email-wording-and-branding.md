### Invitation email: HTML and plain text from Mustache templates an RA can replace, sent in the RA's name

* Status: proposed
* Who: proposed by RL
* When: 2026-12-03
* Related: RAID-1092 (story), RAID-1098 (this change),
  [invitation send failures and alerts](2026-12-02_invitation-send-failures-and-alerts.md),
  [per-RA ORCID updater ADR](2026-10-23_per-ra-orcid-updater.md)


# Context

The invitation email was plain text, built in code, and named neither the
registration agency nor what the researcher was agreeing to. Every RA runs
its own updater (per-RA ORCID updater ADR), so the email must not carry ARDC
branding by default, and an RA must be able to use its own words and look
without changing code or rebuilding the image.

The researcher receives an unexpected email asking them to sign in to ORCID.
To be trusted and to support informed consent, it must say who sends it and
why, what a RAiD is, what permission is asked for and how to withdraw it, and
how to check it is genuine without using the link.


# Decision

* The email is multipart: an HTML and a plain-text version with the same
  words, so it reads well in any client and with images blocked.
* Both are Mustache templates (JMustache, version from the Spring Boot BOM).
  Built-in templates ship in the jar. An RA can replace both with
  `invitation.email.template-dir`. Mustache has no logic beyond sections, so
  an RA template can't run code.
* In the HTML version every value is HTML-escaped, so RAiD content (title,
  service point name) can't add markup. The subject stays fixed, so RAiD
  content never reaches a mail header.
* Templates are checked at startup, by rendering each with every optional
  value set and unset. The updater does not start if a file is missing, the
  syntax is broken, a placeholder is unknown (a missing key throws instead of
  rendering as nothing), or a required placeholder is left out. Required:
  `recipientEmail`, `link`, `agencyName`, `contactEmail`. These are what let a
  researcher tell a genuine email from phishing.
* New required setting `registration-agency-name`. The email is sent in the
  RA's name on behalf of the service point, and the invitation lookup returns
  it so the app can show the same name. A service point with no name from
  the RAiD API falls back to the agency's name.
* Branding settings: `logo-url` (https only), `main-colour` (`#RRGGBB`,
  default a neutral dark grey) and `footer`. White text on the main colour
  must reach a WCAG AA contrast of 4.5:1, or the updater does not start.
  Without a logo, the header shows the agency's name; with one, the name is
  its alt text.
* The built-in wording says that, after permission, the updater writes and
  updates an entry for every RAiD registered with the RA that names the
  researcher's iD, not only this one, because that is what sign-in does.
  It says permission is withdrawn from "Trusted parties" in the ORCID
  account and that entries already added stay, as ORCID's own interface
  states.


# Consequences

* A new required setting: an RA upgrading must set
  `ORCID_UPDATER_REGISTRATION_AGENCY_NAME` or the updater will not start.
  No RA runs the updater yet.
* The invitation lookup response gains a required `registrationAgencyName`.
  The app (RAID-977) can show it; an older app ignores it.
* An RA template is only checked for placeholders, not for wording. An RA
  that rewrites the consent wording owns its accuracy.
* The built-in RAiD definition and the consent wording are drafts until
  checked against ARDC's approved RAiD wording and by privacy and legal
  review.
* The HTML layout uses tables and inline styles for email clients; it has
  not been checked in every client.
