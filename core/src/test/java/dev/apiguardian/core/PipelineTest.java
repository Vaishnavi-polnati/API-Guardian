package dev.apiguardian.core;

import static dev.apiguardian.core.Fx.obj;
import static dev.apiguardian.core.Fx.rs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.ChangeType;
import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.change.Severity;
import dev.apiguardian.core.diff.DiffEngine;
import dev.apiguardian.core.impact.ConsumerFile;
import dev.apiguardian.core.impact.ConsumerUsage;
import dev.apiguardian.core.model.ApiSpec.HttpMethod;
import dev.apiguardian.core.parser.SpecParser;
import dev.apiguardian.core.report.ConsoleRenderer;
import dev.apiguardian.core.report.JsonRenderer;
import dev.apiguardian.core.report.MarkdownRenderer;
import dev.apiguardian.core.report.RenderOptions;
import dev.apiguardian.core.semver.SemverSuggester;
import dev.apiguardian.core.semver.SemverSuggester.Bump;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PipelineTest {
    static final String USERS_V1 = """
            openapi: 3.0.3
            info: {title: Users, version: 1.4.0}
            paths:
              /users/{id}:
                get:
                  parameters:
                    - {name: id, in: path, required: true, schema: {type: integer}}
                  responses:
                    '200':
                      description: ok
                      content:
                        application/json:
                          schema:
                            type: object
                            required: [id, name]
                            properties:
                              id: {type: integer}
                              name: {type: string}
                              email: {type: string}
            """;
    static final String USERS_V2 = USERS_V1.replace("version: 1.4.0", "version: 1.4.1")
            .replace("name: {type: string}", "fullName: {type: string}")
            .replace("required: [id, name]", "required: [id, fullName]")
            .replace("                  email: {type: string}\n", "");

    static final List<ConsumerUsage> USAGES = List.of(
            new ConsumerUsage("Billing Service", "billing@example.com", HttpMethod.GET, "/users/{id}", Direction.RESPONSE, "email"),
            new ConsumerUsage("Mobile App", null, HttpMethod.GET, "/users/{id}", Direction.RESPONSE, "name"),
            new ConsumerUsage("Admin Dashboard", null, HttpMethod.GET, "/users/{id}", null, null));

    private AnalysisResult usersResult() {
        return ApiGuardian.analyze(Fx.parse(USERS_V1), Fx.parse(USERS_V2), GuardianConfig.defaults(), USAGES, null,
                List.of());
    }

    @Test
    void impactNamesTheConsumersHit() {
        AnalysisResult r = usersResult();
        assertThat(r.passed()).isFalse();
        assertThat(r.summary().breaking()).isEqualTo(2);
        assertThat(r.suggestedBump()).isEqualTo(Bump.MAJOR);
        assertThat(r.suggestedVersion()).isEqualTo("2.0.0");
        assertThat(r.warnings()).anyMatch(w -> w.contains("too small"));
        assertThat(affected(r, "name")).containsExactly("Admin Dashboard", "Mobile App");
        assertThat(affected(r, "email")).containsExactly("Admin Dashboard", "Billing Service");
        assertThat(r.consumerOwners()).containsEntry("Billing Service", "billing@example.com");
    }

    private static List<String> affected(AnalysisResult r, String field) {
        return r.changes().stream().filter(c -> field.equals(c.fieldPath())).findFirst().orElseThrow()
                .affectedConsumers();
    }

    @Test
    void requiredParamBreaksEveryCallerEvenWithFieldUsage() {
        String base = Fx.pm("[]");
        String head = Fx.pm("[{name: q, in: query, required: true, schema: {type: string}}]");
        var usage = new ConsumerUsage("Web", null, HttpMethod.GET, "/x", Direction.RESPONSE, "id");
        var r = ApiGuardian.analyze(Fx.parse(base), Fx.parse(head), GuardianConfig.defaults(), List.of(usage), null, List.of());
        assertThat(r.changes().get(0).affectedConsumers()).containsExactly("Web");
    }

    @Test
    void parentAndChildFieldPathsMatch() {
        String base = rs(obj("user: {type: object, properties: {city: {type: string}, zip: {type: string}}}"));
        String head = rs(obj("user: {type: object, properties: {city: {type: string}}}"));
        var parent = new ConsumerUsage("A", null, HttpMethod.GET, "/x", Direction.RESPONSE, "user");
        var other = new ConsumerUsage("B", null, HttpMethod.GET, "/x", Direction.RESPONSE, "other");
        var reqSide = new ConsumerUsage("C", null, HttpMethod.GET, "/x", Direction.REQUEST, "user.zip");
        var r = ApiGuardian.analyze(Fx.parse(base), Fx.parse(head), GuardianConfig.defaults(),
                List.of(parent, other, reqSide), null, List.of());
        assertThat(r.changes().get(0).affectedConsumers()).containsExactly("A");
    }

    @Test
    void selfDiffIsEmptyAndOutputIsDeterministic() {
        assertThat(Fx.analyze(USERS_V1, USERS_V1)).isEmpty();
        assertThat(Fx.analyze(USERS_V1, USERS_V2)).isEqualTo(Fx.analyze(USERS_V1, USERS_V2));
    }

    @Test
    void mirrorDiffSwapsRemovedAndAdded() {
        List<String> forward = Fx.analyze(USERS_V1, USERS_V2).stream().map(c -> c.type().name()).toList();
        List<String> backward = Fx.analyze(USERS_V2, USERS_V1).stream().map(c -> c.type().name()).toList();
        long removedForward = forward.stream().filter(t -> t.equals("PROPERTY_REMOVED")).count();
        long addedBackward = backward.stream().filter(t -> t.startsWith("PROPERTY_ADDED")).count();
        assertThat(removedForward).isEqualTo(2);
        assertThat(addedBackward).isEqualTo(2);
    }

    // ---- parser

    @Test
    void parserRejectsBadInputWithoutThrowing() {
        var parser = new SpecParser();
        assertThat(parser.parse("").ok()).isFalse();
        assertThat(parser.parse("just: some\nrandom: text").ok()).isFalse();
        assertThat(parser.parse("openapi: [broken").errors()).isNotEmpty();
        assertThat(parser.parse(Path.of("does-not-exist.yaml")).errors().get(0)).contains("Cannot read");
        assertThat(parser.parse("x".repeat(SpecParser.MAX_BYTES + 1)).errors().get(0)).contains("5 MB");
    }

    @Test
    void remoteRefsAreNeverFetchedAndAreReported() {
        String yaml = Fx.rs("{$ref: 'http://127.0.0.1:1/never.yaml#/A'}");
        var result = new SpecParser().parse(yaml);
        assertThat(result.ok()).isTrue();
        assertThat(result.warnings()).anyMatch(w -> w.contains("$ref"));
    }

    @Test
    void interlinkedSchemasAreRejectedInsteadOfFillingTheHeap() {
        int n = 12;
        String props = IntStream.range(0, n)
                .mapToObj(i -> "p" + i + ": {$ref: '#/components/schemas/S" + i + "'}")
                .collect(Collectors.joining(", "));
        String schemas = IntStream.range(0, n)
                .mapToObj(i -> "S" + i + ": {type: object, properties: {" + props + "}}")
                .collect(Collectors.joining(", "));

        var result = new SpecParser().parse(Fx.spec("{/a: {get: {responses: {'200': {description: ok, content: "
                + "{application/json: {schema: {$ref: '#/components/schemas/S0'}}}}}}}}",
                "components: {schemas: {" + schemas + "}}"));

        assertThat(result.ok()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.contains("too interlinked"));
    }

    // ---- shared, non-recursive schemas: S0 -> S1 (twice) -> S2 (twice) ... is 2^depth paths in a few KB

    private static String shared(int depth, String leafType, String root) {
        String schemas = IntStream.range(0, depth)
                .mapToObj(i -> "S" + i + ": {type: object, properties: {a: {$ref: '#/components/schemas/S" + (i + 1)
                        + "'}, b: {$ref: '#/components/schemas/S" + (i + 1) + "'}}}")
                .collect(Collectors.joining(", "));
        return Fx.spec("{/x: {get: {responses: {'200': {description: ok, content: {application/json: {schema: " + root
                + "}}}}}}}", "components: {schemas: {" + schemas + ", S" + depth + ": {type: " + leafType + "}}}");
    }

    private static final String S0 = "{$ref: '#/components/schemas/S0'}";

    @Test
    void unchangedSharedSchemasAreComparedOnce() {
        for (String root : List.of(S0, "{oneOf: [" + S0 + "]}")) {
            var base = Fx.parse(shared(28, "string", root));
            var head = Fx.parse(shared(28, "string", root));
            assertThat(assertTimeoutPreemptively(Duration.ofSeconds(10), () -> new DiffEngine().diff(base, head)))
                    .isEmpty();
        }
    }

    @Test
    void sharedSchemasReportEveryPathThatChanged() {
        var changes = Fx.analyze(shared(3, "string", S0), shared(3, "integer", S0));
        assertThat(changes).extracting(Change::fieldPath)
                .containsExactly("a.a.a", "a.a.b", "a.b.a", "a.b.b", "b.a.a", "b.a.b", "b.b.a", "b.b.b");
    }

    @Test
    void sharedSchemasWithAChangeAtTheBottomAreRejected() {
        var base = Fx.parse(shared(22, "string", S0));
        var head = Fx.parse(shared(22, "integer", S0));
        assertTimeoutPreemptively(Duration.ofSeconds(10), () ->
                assertThatThrownBy(() -> new DiffEngine().diff(base, head)).hasMessageContaining("too large"));
    }

    @Test
    void longNamesAboveSharedSchemasCannotFillTheHeap() {
        String root = "{type: object, properties: {" + "n".repeat(1000) + ": " + S0 + "}}";
        var base = Fx.parse(shared(16, "string", root));
        var head = Fx.parse(shared(16, "integer", root));
        assertThatThrownBy(() -> new DiffEngine().diff(base, head)).hasMessageContaining("too large");
    }

    // ---- parser budget: every entry created counts, and a ref met at the top of a site converts once

    private static String sites(int n, String ref) {
        return IntStream.range(0, n).mapToObj(i -> "/p" + i + ": {get: {responses: {'200': {description: ok, "
                + "content: {application/json: {schema: " + ref + "}}}}}}").collect(Collectors.joining(", "));
    }

    private static String props(int n, String schema) {
        return IntStream.range(0, n).mapToObj(i -> "p" + i + ": " + schema).collect(Collectors.joining(", "));
    }

    @Test
    void wideSelfReferencingSchemaIsConvertedOnce() {
        String yaml = Fx.spec("{" + sites(600, "{$ref: '#/components/schemas/T'}") + "}", "components: {schemas: "
                + "{T: {properties: {" + props(5000, "{$ref: '#/components/schemas/T'}") + "}}}}");

        var result = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> new SpecParser().parse(yaml));

        assertThat(result.ok()).isTrue();
    }

    @Test
    void aCutSchemaThatIsRebuiltAtEveryReferenceIsCounted() {
        // A has 300 properties of type B; B has 5000 refs back to A (cut), and B is rebuilt inside every one of them
        String yaml = Fx.spec("{" + sites(1, "{$ref: '#/components/schemas/A'}") + "}", "components: {schemas: {"
                + "A: {properties: {" + props(300, "{$ref: '#/components/schemas/B'}") + "}}, "
                + "B: {properties: {" + props(5000, "{$ref: '#/components/schemas/A'}") + "}}}}");

        var result = new SpecParser().parse(yaml);

        assertThat(result.ok()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.contains("too interlinked"));
    }

    @Test
    void allOfCopiesAreCounted() {
        String wrappers = IntStream.range(0, 300).mapToObj(i -> "W" + i + ": {allOf: [{$ref: '#/components/schemas/Big'}]}")
                .collect(Collectors.joining(", "));
        String paths = IntStream.range(0, 300).mapToObj(i -> "/w" + i + ": {get: {responses: {'200': {description: ok,"
                + " content: {application/json: {schema: {$ref: '#/components/schemas/W" + i + "'}}}}}}}")
                .collect(Collectors.joining(", "));

        var result = new SpecParser().parse(Fx.spec("{" + paths + "}", "components: {schemas: {Big: {properties: {"
                + props(2000, "{type: string}") + "}}, " + wrappers + "}}"));

        assertThat(result.ok()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.contains("too interlinked"));
    }

    @Test
    void twoSchemasThatReferenceEachOtherAreCheapAtEverySite() {
        String fields = IntStream.range(0, 40).mapToObj(i -> "f" + i + ": {type: string}").collect(Collectors.joining(", "));
        String required = IntStream.range(0, 20).mapToObj(i -> "f" + i).collect(Collectors.joining(", "));
        String content = "content: {application/json: {schema: {$ref: '#/components/schemas/Order'}}}";
        String paths = IntStream.range(0, 600).mapToObj(i -> "/o" + i + ": {post: {requestBody: {" + content
                + "}, responses: {'200': {description: ok, " + content + "}, '201': {description: ok, " + content
                + "}}}}").collect(Collectors.joining(", "));
        String yaml = Fx.spec("{" + paths + "}", "components: {schemas: {"
                + "Order: {type: object, required: [" + required + "], properties: {customer: {$ref: '#/components/schemas/Customer'}, " + fields + "}}, "
                + "Customer: {type: object, required: [" + required + "], properties: {order: {$ref: '#/components/schemas/Order'}, " + fields + "}}}}");

        var result = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> new SpecParser().parse(yaml));

        assertThat(result.errors()).isEmpty();
        assertThat(result.spec().paths()).hasSize(600);
    }

    @Test
    void deeplyNestedDocumentIsAnErrorNotAStackOverflow() {
        String yaml = "openapi: 3.0.3\ninfo: {title: t, version: 1}\nx: " + "[".repeat(200_000) + "]".repeat(200_000)
                + "\npaths: {}\n";

        var result = new SpecParser().parse(yaml);

        assertThat(result.ok()).isFalse();
    }

    // ---- diff: legit specs keep working, and the cache key includes the direction

    private static String moneySpec(int currencies) {
        String enumValues = IntStream.range(0, currencies).mapToObj(i -> "c" + i).collect(Collectors.joining(", "));
        String fields = IntStream.range(0, 6).mapToObj(i -> "m" + i + ": {$ref: '#/components/schemas/Money'}")
                .collect(Collectors.joining(", "));
        return Fx.spec("{" + sites(600, "{$ref: '#/components/schemas/R'}") + "}", "components: {schemas: {"
                + "R: {type: object, properties: {" + fields + "}}, "
                + "Money: {type: object, properties: {amount: {type: number}, currency: {$ref: '#/components/schemas/Currency'}}}, "
                + "Currency: {type: string, enum: [" + enumValues + "]}}}");
    }

    @Test
    void sixHundredEndpointsSharingAnEnumDoNotTripTheBudget() {
        var changes = Fx.analyze(moneySpec(150), moneySpec(151));

        assertThat(changes).hasSize(600 * 6);
    }

    @Test
    void aWidenedRequestTypeDoesNotHideANarrowedResponseType() {
        String yaml = "{/x: {post: {requestBody: {content: {application/json: {schema: SCHEMA}}}, responses: "
                + "{'200': {description: ok, content: {application/json: {schema: SCHEMA}}}}}}}";

        var changes = Fx.analyze(Fx.spec(yaml.replace("SCHEMA", "{type: string}")), Fx.spec(yaml.replace("SCHEMA", "{}")));

        assertThat(changes).extracting(Fx::brief).containsExactly("BREAKING TYPE_CHANGED");
    }

    @Test
    void swagger2IsConverted() {
        String yaml = """
                swagger: '2.0'
                info: {title: Old, version: 1.0.0}
                paths:
                  /a:
                    get:
                      responses:
                        '200': {description: ok, schema: {type: object, properties: {id: {type: integer}}}}
                """;
        var result = new SpecParser().parse(yaml);
        assertThat(result.ok()).isTrue();
        assertThat(result.spec().paths()).containsKey("/a");
    }

    // ---- config, thresholds

    @Test
    void failOnThresholds() {
        String base = rs(obj("status: {type: string, enum: [a]}"));
        String head = rs(obj("status: {type: string, enum: [a, b]}")); // RISKY only
        var b = Fx.parse(base);
        var h = Fx.parse(head);
        var cfg = GuardianConfig.defaults();
        assertThat(ApiGuardian.analyze(b, h, cfg, List.of(), null, List.of()).passed()).isTrue();
        assertThat(ApiGuardian.analyze(b, h, cfg, List.of(), FailOn.RISKY, List.of()).passed()).isFalse();
        assertThat(ApiGuardian.analyze(Fx.parse(USERS_V1), Fx.parse(USERS_V2), cfg, List.of(), FailOn.NONE, List.of())
                .passed()).isTrue();
    }

    @Test
    void configOverridesIgnoresAndThreshold(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("apiguardian.yml");
        Files.writeString(file, """
                rules:
                  ENUM_VALUE_ADDED: SAFE
                  OPERATION_ID_CHANGED: IGNORE
                ignorePaths:
                  - /internal/**
                  - /x
                failOn: risky
                """);
        GuardianConfig cfg = GuardianConfig.load(file);
        assertThat(cfg.failOn()).isEqualTo(FailOn.RISKY);
        assertThat(cfg.isIgnoredPath("/internal/a/b")).isTrue();
        assertThat(cfg.isIgnoredPath("/internalx")).isFalse();
        assertThat(cfg.isIgnoredPath("/x")).isTrue();
        assertThat(cfg.isIgnoredPath("/x/y")).isFalse();

        var r = ApiGuardian.analyze(Fx.parse(rs(obj("s: {type: string, enum: [a]}")).replace("/x", "/y")),
                Fx.parse(rs(obj("s: {type: string, enum: [a, b]}")).replace("/x", "/y")), cfg, List.of(), null, List.of());
        assertThat(r.changes()).extracting(Change::severity).containsExactly(Severity.SAFE);

        var ignored = ApiGuardian.analyze(Fx.parse(USERS_V1), Fx.parse(USERS_V2),
                new GuardianConfig(java.util.Map.of(), java.util.Set.of(ChangeType.PROPERTY_REMOVED), List.of(), null),
                List.of(), null, List.of());
        assertThat(ignored.summary().breaking()).isZero();
    }

    @Test
    void badConfigFailsLoudly(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("bad.yml");
        Files.writeString(file, "rules:\n  NOT_A_RULE: SAFE\n");
        assertThatThrownBy(() -> GuardianConfig.load(file)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("NOT_A_RULE");
    }

    @Test
    void consumersFileLoads(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("consumers.yml");
        Files.writeString(file, """
                consumers:
                  - name: Billing
                    owner: b@example.com
                    uses:
                      - {method: GET, path: '/users/{id}', response: [id, email]}
                      - {method: POST, path: /users}
                """);
        List<ConsumerUsage> usages = ConsumerFile.load(file);
        assertThat(usages).hasSize(3);
        assertThat(usages.get(2).fieldPath()).isNull();
        Files.writeString(file, "consumers:\n  - name: X\n    uses:\n      - {method: NOPE, path: /a}\n");
        assertThatThrownBy(() -> ConsumerFile.load(file)).hasMessageContaining("unknown HTTP method");
    }

    // ---- semver

    @Test
    void semverRules() {
        assertThat(SemverSuggester.suggest(List.of())).isEqualTo(Bump.NONE);
        assertThat(SemverSuggester.nextVersion("1.4.2", Bump.MAJOR)).isEqualTo("2.0.0");
        assertThat(SemverSuggester.nextVersion("1.4.2", Bump.MINOR)).isEqualTo("1.5.0");
        assertThat(SemverSuggester.nextVersion("1.4.2", Bump.PATCH)).isEqualTo("1.4.3");
        assertThat(SemverSuggester.nextVersion("beta", Bump.MAJOR)).isNull();
        assertThat(SemverSuggester.versionWarning("1.0.0", "2.0.0", Bump.MAJOR)).isNull();
        assertThat(SemverSuggester.versionWarning("1.0.0", "1.1.0", Bump.MAJOR)).contains("too small");
        assertThat(SemverSuggester.versionWarning("1.0.0", "1.0.0", Bump.MAJOR)).isNull(); // not bumped yet
        assertThat(SemverSuggester.versionWarning("x", "y", Bump.MAJOR)).isNull();
        // numbers that do not fit an int count as not semver
        assertThat(SemverSuggester.nextVersion("99999999999.0.0", Bump.MAJOR)).isNull();
        assertThat(SemverSuggester.versionWarning("1.0.0", "1.99999999999.0", Bump.MAJOR)).isNull();
        assertThat(SemverSuggester.nextVersion("2147483647.0.0", Bump.MAJOR)).isEqualTo("2147483648.0.0");
        assertThat(SemverSuggester.nextVersion("1.2147483647.0", Bump.MINOR)).isEqualTo("1.2147483648.0");
        assertThat(SemverSuggester.nextVersion("1.0.2147483647", Bump.PATCH)).isEqualTo("1.0.2147483648");

        var safeAdd = Fx.analyze(rs(obj("id: {type: integer}")), rs(obj("id: {type: integer}, a: {type: string}")));
        assertThat(SemverSuggester.suggest(safeAdd)).isEqualTo(Bump.MINOR);
        var docOnly = Fx.analyze(Fx.spec("{/x: {get: {summary: a, responses: " + Fx.OK + "}}}"),
                Fx.spec("{/x: {get: {summary: b, responses: " + Fx.OK + "}}}"));
        assertThat(SemverSuggester.suggest(docOnly)).isEqualTo(Bump.PATCH);
    }

    // ---- renderers

    @Test
    void markdownIsMarkedAndInert() {
        String md = new MarkdownRenderer().render(usersResult(), RenderOptions.defaults());
        assertThat(md).startsWith(MarkdownRenderer.MARKER).contains("Billing Service", "MAJOR", "Failed");
        String evil = Fx.rs(obj("'a`|<img>': {type: string}")).replace("string}}}", "string}}}");
        var r = ApiGuardian.analyze(Fx.parse(evil), Fx.parse(rs(obj("z: {type: string}"))), GuardianConfig.defaults(),
                List.of(), null, List.of());
        String out = new MarkdownRenderer().render(r, RenderOptions.defaults());
        assertThat(out).doesNotContain("a`|");
    }

    @Test
    void consoleShowsGroupsAndHonoursSafeFlag() {
        var opts = RenderOptions.defaults();
        String text = new ConsoleRenderer().render(usersResult(), opts);
        assertThat(text).contains("BREAKING (2)", "affects: Admin Dashboard, Mobile App", "Result: FAILED")
                .doesNotContain("SAFE (");
        String withSafe = new ConsoleRenderer().render(usersResult(),
                new RenderOptions(true, true, false, "a", "b"));
        assertThat(withSafe).contains("SAFE (1)").contains("\u001B[");
    }

    @Test
    void jsonIsValidAndStable() throws IOException {
        String json = new JsonRenderer().render(usersResult(), RenderOptions.defaults());
        JsonNode root = new ObjectMapper().readTree(json);
        assertThat(root.get("passed").asBoolean()).isFalse();
        assertThat(root.get("summary").get("breaking").asInt()).isEqualTo(2);
        assertThat(root.get("changes").get(0).get("type").asText()).isNotBlank();
        assertThat(new JsonRenderer().render(usersResult(), RenderOptions.defaults())).isEqualTo(json);
    }

    @Test
    void yamlAliasBombIsRejectedNotAccepted() {
        StringBuilder y = new StringBuilder("openapi: 3.0.3\na: &a [x,x,x,x,x,x,x,x,x]\n");
        char prev = 'a';
        for (char c = 'b'; c <= 'i'; c++) {
            y.append(c).append(": &").append(c).append(" [").append(("*" + prev + ",").repeat(8)).append('*')
                    .append(prev).append("]\n");
            prev = c;
        }
        y.append("paths: {}\n");
        var result = new SpecParser().parse(y.toString());
        assertThat(result.ok()).isFalse();
        assertThat(result.errors()).isNotEmpty();
    }

    @Test
    void markdownStaysUnderGithubCommentLimit() {
        StringBuilder props = new StringBuilder();
        for (int i = 0; i < 400; i++) {
            props.append(i == 0 ? "" : ", ").append("field").append(i).append(": {type: string}");
        }
        // an unbounded consumers file: 200 consumers with very long names and owners
        List<ConsumerUsage> usages = new java.util.ArrayList<>();
        for (int i = 0; i < 200; i++) {
            usages.add(new ConsumerUsage(String.format("%03d", i) + "n".repeat(500), "o".repeat(600) + "@x.io",
                    HttpMethod.GET, "/x", null, null));
        }
        var r = ApiGuardian.analyze(Fx.parse(rs(obj(props.toString()))), Fx.parse(rs("{type: object, properties: {}}")),
                GuardianConfig.defaults(), usages, null, List.of());
        assertThat(r.summary().breaking()).isEqualTo(400);
        String md = new MarkdownRenderer().render(r, RenderOptions.defaults());
        assertThat(md.length()).isLessThan(65_536);
        assertThat(md).contains("and 350 more").contains("and 150 more");
    }

    @Test
    void docChangesAreHiddenUnlessAsked() {
        var r = ApiGuardian.analyze(Fx.parse(Fx.spec("{/x: {get: {summary: a, responses: " + Fx.OK + "}}}")),
                Fx.parse(Fx.spec("{/x: {get: {summary: b, responses: " + Fx.OK + "}}}")), GuardianConfig.defaults(),
                List.of(), null, List.of());
        var shown = new RenderOptions(false, true, true, "a", "b");
        assertThat(new ConsoleRenderer().render(r, RenderOptions.defaults())).doesNotContain("summary");
        assertThat(new ConsoleRenderer().render(r, shown)).contains("summary");
        assertThat(new JsonRenderer().render(r, shown)).contains("DOC_CHANGED");
        assertThat(new JsonRenderer().render(r, RenderOptions.defaults())).doesNotContain("DOC_CHANGED");
    }
}
