package dev.apiguardian.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CliTest {
    private static final String S = Path.of("..", "samples").toString().replace('\\', '/');
    private static final String V1 = S + "/user-service-v1.yaml";
    private static final String BREAKING = S + "/user-service-v2-breaking.yaml";
    private static final String FIXED = S + "/user-service-v2-fixed.yaml";
    private static final String CONSUMERS = S + "/consumers.yml";

    private record Run(int code, String out, String err) {}

    private static Run run(String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int code = Main.run(new PrintWriter(out), new PrintWriter(err), args);
        return new Run(code, out.toString(), err.toString());
    }

    @Test
    void breakingChangeFailsWithImpact() {
        Run r = run("diff", V1, BREAKING, "--consumers", CONSUMERS, "--no-color");
        assertThat(r.code()).isEqualTo(1);
        assertThat(r.out()).contains("BREAKING", "Billing Service", "Mobile App", "Admin Dashboard", "Result: FAILED",
                "owner: billing-team@example.com");
    }

    @Test
    void deprecatingInsteadOfRemovingPasses() {
        Run r = run("diff", V1, FIXED, "--include-safe");
        assertThat(r.code()).isZero();
        assertThat(r.out()).contains("Result: PASSED", "SAFE (");
    }

    @Test
    void failOnNoneAlwaysExitsZero() {
        assertThat(run("diff", V1, BREAKING, "--fail-on", "none").code()).isZero();
        assertThat(run("diff", V1, BREAKING, "--fail-on", "NONE").code()).isZero();
    }

    @Test
    void riskyThresholdFailsOnRiskyOnly() {
        Path risky = Path.of(S, "petstore-v1.yaml");
        assertThat(run("diff", risky.toString(), risky.toString(), "--fail-on", "risky").code()).isZero();
    }

    @Test
    void jsonAndMarkdownFormats(@TempDir Path dir) throws IOException {
        Run json = run("diff", V1, BREAKING, "--format", "json");
        assertThat(json.code()).isEqualTo(1);
        assertThat(json.out().trim()).startsWith("{").endsWith("}").contains("\"passed\" : false");

        Path file = dir.resolve("report.md");
        Run md = run("diff", V1, BREAKING, "--format", "markdown", "--output", file.toString());
        assertThat(md.code()).isEqualTo(1);
        assertThat(md.out()).isEmpty();
        assertThat(Files.readString(file)).startsWith("<!-- api-guardian -->");
    }

    @Test
    void configFileIsApplied(@TempDir Path dir) throws IOException {
        Path cfg = dir.resolve("c.yml");
        Files.writeString(cfg, "ignorePaths:\n  - /users/**\n  - /users\n");
        Run r = run("diff", V1, BREAKING, "--config", cfg.toString());
        assertThat(r.code()).isZero();
    }

    @Test
    void realWorldStyleSpecsWork() {
        Run r = run("diff", S + "/petstore-v1.yaml", S + "/petstore-v2.yaml", "--no-color");
        assertThat(r.code()).isEqualTo(1);
        assertThat(r.out()).contains("limit", "petId", "owner");
    }

    @Test
    void unreadableSpecIsAnErrorNotAPass(@TempDir Path dir) throws IOException {
        Run missing = run("diff", V1, dir.resolve("nope.yaml").toString());
        assertThat(missing.code()).isEqualTo(2);
        assertThat(missing.err()).contains("error:");

        Path junk = dir.resolve("junk.yaml");
        Files.writeString(junk, "hello: world\n");
        assertThat(run("diff", V1, junk.toString()).code()).isEqualTo(2);
    }

    @Test
    void comparisonThatIsTooLargeIsAnError(@TempDir Path dir) throws IOException {
        Path base = Files.writeString(dir.resolve("base.yaml"), sharedSchemas("string"));
        Path head = Files.writeString(dir.resolve("head.yaml"), sharedSchemas("integer"));

        Run r = run("diff", base.toString(), head.toString());

        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("error:", "too large");
    }

    /** 17 levels, each referencing the next one twice. */
    private static String sharedSchemas(String leafType) {
        StringBuilder sb = new StringBuilder("openapi: 3.0.3\ninfo: {title: t, version: 1.0.0}\npaths: {/s: {get: "
                + "{responses: {'200': {description: ok, content: {application/json: {schema: "
                + "{$ref: '#/components/schemas/S0'}}}}}}}}\ncomponents:\n  schemas:\n");
        for (int i = 0; i < 17; i++) {
            String next = "{$ref: '#/components/schemas/S" + (i + 1) + "'}";
            sb.append("    S").append(i).append(": {type: object, properties: {a: ").append(next).append(", b: ")
                    .append(next).append("}}\n");
        }
        return sb.append("    S17: {type: ").append(leafType).append("}\n").toString();
    }

    @Test
    void hugeVersionNumberIsNotACrash(@TempDir Path dir) throws IOException {
        Path spec = Files.writeString(dir.resolve("v.yaml"),
                "openapi: 3.0.3\ninfo: {title: t, version: 99999999999.0.0}\npaths: {}\n");

        assertThat(run("diff", spec.toString(), spec.toString()).code()).isZero();
    }

    @Test
    void usageErrorsExitTwo() {
        assertThat(run("diff", V1).code()).isEqualTo(2);
        assertThat(run("diff", V1, FIXED, "--format", "pdf").code()).isEqualTo(2);
        assertThat(run("diff", V1, FIXED, "--consumers", "no-such-file.yml").code()).isEqualTo(2);
    }

    @Test
    void validateAndVersion(@TempDir Path dir) throws IOException {
        assertThat(run("validate", V1).code()).isZero();
        Path bad = dir.resolve("bad.yaml");
        Files.writeString(bad, "nope: true\n");
        assertThat(run("validate", bad.toString()).code()).isEqualTo(2);
        Run v = run("version");
        assertThat(v.code()).isZero();
        assertThat(v.out()).startsWith("apiguardian ");
        assertThat(run().out()).contains("Usage:", "[COMMAND]");
        assertThat(run("--help").code()).isZero();
    }
}
