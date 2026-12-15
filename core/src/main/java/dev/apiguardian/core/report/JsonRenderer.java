package dev.apiguardian.core.report;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import dev.apiguardian.core.AnalysisResult;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.ChangeType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Machine-readable report. Field order is fixed by the records and map insertion order. */
public final class JsonRenderer {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    public String render(AnalysisResult r, RenderOptions o) {
        List<Change> changes = r.changes().stream()
                .filter(c -> o.includeDocs() || c.type() != ChangeType.DOC_CHANGED).toList();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("passed", r.passed());
        root.put("failOn", r.failOn());
        root.put("suggestedBump", r.suggestedBump());
        root.put("suggestedVersion", r.suggestedVersion());
        root.put("baseVersion", r.baseVersion());
        root.put("headVersion", r.headVersion());
        root.put("summary", r.summary());
        root.put("warnings", r.warnings());
        root.put("changes", changes);
        try {
            return MAPPER.writeValueAsString(root) + "\n";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write JSON report", e);
        }
    }
}
