package au.org.raid.orcidupdater.raidapi;

import java.util.List;

/**
 * What the updater needs from a RAiD to invite its contributors.
 *
 * @param raidUrl the RAiD's identifier as a URL (identifier.id), where its landing page is found;
 *                null if the RAiD API returned none
 * @param open    whether the RAiD is open access. An embargoed RAiD's landing page does not show
 *                its title, so the invitation does not wait for it or link to it.
 */
public record RaidSummary(String handle, String title, String servicePointName, List<String> contributorIds,
                          String raidUrl, boolean open) {
}
