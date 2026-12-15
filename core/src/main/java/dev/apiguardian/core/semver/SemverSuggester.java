package dev.apiguardian.core.semver;

import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.ChangeType;
import dev.apiguardian.core.change.Severity;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SemverSuggester {
    public enum Bump { NONE, PATCH, MINOR, MAJOR }

    private static final Pattern VERSION = Pattern.compile("^v?(\\d+)\\.(\\d+)\\.(\\d+)");

    private SemverSuggester() {}

    public static Bump suggest(List<Change> changes) {
        if (changes.isEmpty()) {
            return Bump.NONE;
        }
        if (changes.stream().anyMatch(c -> c.severity() == Severity.BREAKING)) {
            return Bump.MAJOR;
        }
        return changes.stream().anyMatch(c -> c.type() != ChangeType.DOC_CHANGED) ? Bump.MINOR : Bump.PATCH;
    }

    /** The version after applying the bump, or null if the base version is not MAJOR.MINOR.PATCH. */
    public static String nextVersion(String base, Bump bump) {
        long[] v = parse(base); // long: adding one to Integer.MAX_VALUE must not wrap
        if (v == null || bump == Bump.NONE) {
            return null;
        }
        return switch (bump) {
            case MAJOR -> (v[0] + 1) + ".0.0";
            case MINOR -> v[0] + "." + (v[1] + 1) + ".0";
            default -> v[0] + "." + v[1] + "." + (v[2] + 1);
        };
    }

    /** A warning when the author bumped the declared version less than the changes need, else null. */
    public static String versionWarning(String baseVersion, String headVersion, Bump suggested) {
        long[] b = parse(baseVersion);
        long[] h = parse(headVersion);
        if (b == null || h == null || suggested.ordinal() < Bump.MINOR.ordinal()) {
            return null;
        }
        Bump actual = h[0] > b[0] ? Bump.MAJOR : h[0] < b[0] ? Bump.NONE
                : h[1] > b[1] ? Bump.MINOR : h[1] < b[1] ? Bump.NONE
                : h[2] > b[2] ? Bump.PATCH : Bump.NONE;
        if (actual == Bump.NONE || actual.ordinal() >= suggested.ordinal()) {
            return null;
        }
        return "Version bump too small: " + baseVersion + " -> " + headVersion + " is only " + actual
                + ", but the changes need " + suggested;
    }

    private static long[] parse(String version) {
        if (version == null) {
            return null;
        }
        Matcher m = VERSION.matcher(version.trim());
        if (!m.find()) {
            return null;
        }
        try {
            return new long[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))};
        } catch (NumberFormatException e) {
            return null; // too large to count as a version number: treated like any other non-semver text
        }
    }
}
