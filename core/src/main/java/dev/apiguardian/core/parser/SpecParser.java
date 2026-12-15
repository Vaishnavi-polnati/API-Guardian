package dev.apiguardian.core.parser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import dev.apiguardian.core.model.ApiSpec;
import io.swagger.parser.OpenAPIParser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Reads an OpenAPI 3.x (or Swagger 2.0) document into {@link ApiSpec}. Never throws for bad input. */
public final class SpecParser {
    public static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    static {
        // swagger-parser's default (10 million) takes ~30 s to reject an alias bomb; 1 million takes a few seconds
        if (System.getProperty("maxYamlReferences") == null) {
            System.setProperty("maxYamlReferences", "1000000");
        }
    }

    public record ParseResult(ApiSpec spec, List<String> warnings, List<String> errors) {
        public boolean ok() {
            return spec != null && errors.isEmpty();
        }
    }

    public ParseResult parse(Path file) {
        try {
            if (Files.size(file) > MAX_BYTES) {
                return failure("Spec is larger than 5 MB: " + file);
            }
            return parse(Files.readString(file));
        } catch (IOException e) {
            return failure("Cannot read " + file + " (" + e.getClass().getSimpleName() + ")");
        }
    }

    public ParseResult parse(String content) {
        if (content == null || content.isBlank()) {
            return failure("Spec is empty");
        }
        if (content.length() > MAX_BYTES) {
            return failure("Spec is larger than 5 MB");
        }
        try {
            JsonNode root = YAML.readTree(content);
            if (root == null || !(root.has("openapi") || root.has("swagger"))) {
                return failure("Not an OpenAPI document: missing top-level 'openapi' or 'swagger' field");
            }
            ParseOptions options = new ParseOptions();
            options.setResolve(false); // we resolve local refs ourselves; remote refs are never fetched
            SwaggerParseResult result = new OpenAPIParser().readContents(content, null, options);
            List<String> messages = result.getMessages() == null ? List.of() : result.getMessages();
            if (result.getOpenAPI() == null || result.getOpenAPI().getOpenapi() == null) {
                List<String> errors = new ArrayList<>(messages);
                errors.add(0, "Not a valid OpenAPI document (missing 'openapi' or 'swagger' version field)");
                return new ParseResult(null, List.of(), errors);
            }
            // a tripped YAML safety limit (alias bomb) is fatal, not a warning
            List<String> fatal = messages.stream().filter(m -> m.contains("exceeds max") || m.contains("snake-yaml")).toList();
            if (!fatal.isEmpty()) {
                return new ParseResult(null, List.of(), fatal);
            }
            Set<String> warnings = new LinkedHashSet<>(messages);
            ApiSpec spec = new SpecConverter(result.getOpenAPI(), warnings).convert();
            return new ParseResult(spec, new ArrayList<>(warnings), List.of());
        } catch (StackOverflowError e) {
            return failure("Spec is nested too deeply");
        } catch (IOException | RuntimeException e) {
            String msg = String.valueOf(e.getMessage());
            return failure("Spec could not be processed: " + msg.lines().findFirst().orElse(msg));
        }
    }

    private static ParseResult failure(String message) {
        return new ParseResult(null, List.of(), List.of(message));
    }
}
