package dev.apiguardian.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import dev.apiguardian.core.change.ChangeType;
import dev.apiguardian.core.change.Severity;
import java.io.IOException;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** apiguardian.yml: severity overrides, ignored change types, ignored paths and the default fail threshold. */
public record GuardianConfig(Map<ChangeType, Severity> severityOverrides, Set<ChangeType> ignoredTypes,
                             List<String> ignorePaths, FailOn failOn) {

    public static GuardianConfig defaults() {
        return new GuardianConfig(Map.of(), Set.of(), List.of(), null);
    }

    public static GuardianConfig load(Path file) throws IOException {
        JsonNode root = new ObjectMapper(new YAMLFactory()).readTree(file.toFile());
        if (root == null || root.isMissingNode() || root.isNull()) {
            return defaults();
        }
        Map<ChangeType, Severity> overrides = new EnumMap<>(ChangeType.class);
        Set<ChangeType> ignored = EnumSet.noneOf(ChangeType.class);
        root.path("rules").fields().forEachRemaining(e -> {
            ChangeType type = parseEnum(ChangeType.class, e.getKey(), "rule");
            String value = e.getValue().asText().toUpperCase();
            if (value.equals("IGNORE")) {
                ignored.add(type);
            } else {
                overrides.put(type, parseEnum(Severity.class, value, "severity"));
            }
        });
        List<String> paths = new ArrayList<>();
        root.path("ignorePaths").forEach(n -> paths.add(n.asText()));
        FailOn failOn = root.hasNonNull("failOn") ? parseEnum(FailOn.class, root.get("failOn").asText(), "failOn") : null;
        return new GuardianConfig(overrides, ignored, paths, failOn);
    }

    /** Glob match: "*" stays inside a segment, "**" crosses segments. */
    public boolean isIgnoredPath(String path) {
        return path != null && ignorePaths.stream().anyMatch(glob -> toRegex(glob).matcher(path).matches());
    }

    private static Pattern toRegex(String glob) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char ch = glob.charAt(i);
            if (ch == '*' && i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                sb.append(".*");
                i++;
            } else if (ch == '*') {
                sb.append("[^/]*");
            } else {
                sb.append(Pattern.quote(String.valueOf(ch)));
            }
        }
        return Pattern.compile(sb.toString());
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, String what) {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown " + what + " in config: " + value);
        }
    }
}
