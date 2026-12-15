package dev.apiguardian.core.impact;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.model.ApiSpec.HttpMethod;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Loads consumers.yml (standalone mode) into usage records. */
public final class ConsumerFile {
    private ConsumerFile() {}

    public static List<ConsumerUsage> load(Path file) throws IOException {
        JsonNode root = new ObjectMapper(new YAMLFactory()).readTree(file.toFile());
        List<ConsumerUsage> out = new ArrayList<>();
        if (root == null) {
            return out;
        }
        for (JsonNode consumer : root.path("consumers")) {
            String name = required(consumer, "name");
            String owner = consumer.hasNonNull("owner") ? consumer.get("owner").asText() : null;
            for (JsonNode use : consumer.path("uses")) {
                HttpMethod method;
                try {
                    method = HttpMethod.valueOf(required(use, "method").toUpperCase());
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Consumer " + name + ": unknown HTTP method " + use.get("method"));
                }
                String path = required(use, "path");
                boolean fields = false;
                for (JsonNode f : use.path("request")) {
                    out.add(new ConsumerUsage(name, owner, method, path, Direction.REQUEST, f.asText()));
                    fields = true;
                }
                for (JsonNode f : use.path("response")) {
                    out.add(new ConsumerUsage(name, owner, method, path, Direction.RESPONSE, f.asText()));
                    fields = true;
                }
                if (!fields) {
                    out.add(new ConsumerUsage(name, owner, method, path, null, null));
                }
            }
        }
        return out;
    }

    private static String required(JsonNode node, String field) {
        if (!node.hasNonNull(field)) {
            throw new IllegalArgumentException("Consumers file: missing '" + field + "'");
        }
        return node.get(field).asText();
    }
}
