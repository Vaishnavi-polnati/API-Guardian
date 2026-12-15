package dev.apiguardian.core.diff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.apiguardian.core.Fx;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class DiffBudgetTest {

    /** Every endpoint has its own schema (a different maxLength), so nothing is shared and nothing is cached. */
    private static String spec(String type, int endpoints) {
        String paths = IntStream.range(0, endpoints).mapToObj(e -> {
            String fields = IntStream.range(0, 20).mapToObj(i -> "f" + i + ": {type: " + type + ", maxLength: " + e + "}")
                    .collect(Collectors.joining(", "));
            return "/p" + e + ": {get: {responses: {'200': {description: ok, content: {application/json: "
                    + "{schema: {type: object, properties: {" + fields + "}}}}}}}}";
        }).collect(Collectors.joining(", "));
        return Fx.spec("{" + paths + "}");
    }

    @Test
    void visitCapTripsAloneWhenThereAreFewChanges() {
        var base = Fx.parse(spec("string", 20));
        var head = Fx.parse(spec("string", 20));

        // about 800 steps (20 endpoints x 20 properties, each counted twice): fine at 2000, too many at 100
        assertThat(new DiffEngine(2000, 100_000).diff(base, head)).isEmpty();
        assertThatThrownBy(() -> new DiffEngine(100, 100_000).diff(base, head))
                .isInstanceOf(DiffEngine.TooLargeException.class).hasMessageContaining("steps");
    }

    @Test
    void changeCapTripsAloneWhenThereAreFewVisits() {
        var base = Fx.parse(spec("string", 20));
        var head = Fx.parse(spec("integer", 20));

        assertThatThrownBy(() -> new DiffEngine(1_000_000, 100).diff(base, head))
                .isInstanceOf(DiffEngine.TooLargeException.class).hasMessageContaining("changes");
    }

    /** T has n properties that all refer back to T (cut children), and s paths return T; head renames the last one. */
    private static String wide(int n, int s, String lastName) {
        String props = IntStream.range(0, n).mapToObj(i -> (i == n - 1 ? lastName : "p" + i)
                + ": {$ref: '#/components/schemas/T'}").collect(Collectors.joining(", "));
        String paths = IntStream.range(0, s).mapToObj(i -> "/p" + i + ": {get: {responses: {'200': {description: ok, "
                + "content: {application/json: {schema: {$ref: '#/components/schemas/T'}}}}}}}")
                .collect(Collectors.joining(", "));
        return Fx.spec("{" + paths + "}", "components: {schemas: {T: {type: object, properties: {" + props + "}}}}");
    }

    @Test
    void walkingManyPropertiesOfARepeatedSchemaIsCharged() {
        var base = Fx.parse(wide(200, 100, "p199"));
        var head = Fx.parse(wide(200, 100, "renamed"));

        // 100 paths x 200 properties is 20,000 steps even though every child is a cut-off point
        assertThatThrownBy(() -> new DiffEngine(10_000, 1_000_000).diff(base, head))
                .isInstanceOf(DiffEngine.TooLargeException.class).hasMessageContaining("steps");
        assertThat(new DiffEngine(1_000_000, 1_000_000).diff(base, head)).hasSize(200);
    }

    @Test
    void manyAddedAndRemovedParametersAreCharged() {
        String paramsA = IntStream.range(0, 300).mapToObj(i -> "{name: a" + i + ", in: query, schema: {type: string}}")
                .collect(Collectors.joining(", "));
        String paramsB = IntStream.range(0, 300).mapToObj(i -> "{name: b" + i + ", in: query, schema: {type: string}}")
                .collect(Collectors.joining(", "));
        var base = Fx.parse(Fx.pm("[" + paramsA + "]"));
        var head = Fx.parse(Fx.pm("[" + paramsB + "]"));

        // matching 300 removed against 300 added parameters is 90,000 comparisons
        assertThatThrownBy(() -> new DiffEngine(50_000, 1_000_000).diff(base, head))
                .isInstanceOf(DiffEngine.TooLargeException.class).hasMessageContaining("steps");
    }
}
