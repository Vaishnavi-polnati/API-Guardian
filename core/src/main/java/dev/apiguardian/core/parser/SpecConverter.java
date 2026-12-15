package dev.apiguardian.core.parser;

import dev.apiguardian.core.model.ApiSpec;
import dev.apiguardian.core.model.ApiSpec.Constraints;
import dev.apiguardian.core.model.ApiSpec.HttpMethod;
import dev.apiguardian.core.model.ApiSpec.Operation;
import dev.apiguardian.core.model.ApiSpec.ParamLocation;
import dev.apiguardian.core.model.ApiSpec.Parameter;
import dev.apiguardian.core.model.ApiSpec.PathItem;
import dev.apiguardian.core.model.ApiSpec.RequestBody;
import dev.apiguardian.core.model.ApiSpec.ResponseDef;
import dev.apiguardian.core.model.ApiSpec.SchemaNode;
import dev.apiguardian.core.model.ApiSpec.SecurityRequirement;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.Schema;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Converts swagger-parser objects into the internal model. The parser runs with resolve=false, so every
 * $ref is resolved here and only local "#/components/..." refs are followed (no network, no SSRF).
 */
@SuppressWarnings({"rawtypes", "unchecked"})
final class SpecConverter {
    private static final String SCHEMA_REF = "#/components/schemas/";
    private static final int MAX_REF_DEPTH = 30;
    /**
     * Schemas that reference each other are not cached, so the work grows factorially: a few KB fill the heap.
     * Every node and every entry copied or created in one (properties, required names, enum values, allOf members)
     * counts, so the memory that is built is bounded, not just the recursion.
     */
    private static final int MAX_SCHEMA_WORK = 200_000;

    private final OpenAPI api;
    private final Set<String> warnings;
    /** Only schemas converted without hitting a recursion cut are cached, so the cache is context free. */
    private final Map<String, SchemaNode> cache = new HashMap<>();
    /** A ref met with an empty stack always converts the same way, cuts included, so it is converted once. */
    private final Map<String, SchemaNode> fromRoot = new HashMap<>();
    private int cuts;
    private int work;

    SpecConverter(OpenAPI api, Set<String> warnings) {
        this.api = api;
        this.warnings = warnings;
    }

    ApiSpec convert() {
        Map<String, PathItem> paths = new TreeMap<>();
        if (api.getPaths() != null) {
            api.getPaths().forEach((path, item) -> {
                if (item.get$ref() != null) {
                    warnings.add("Path " + path + " uses $ref and was skipped");
                    return;
                }
                Map<HttpMethod, Operation> ops = new EnumMap<>(HttpMethod.class);
                item.readOperationsMap().forEach((m, op) -> {
                    HttpMethod method = HttpMethod.valueOf(m.name());
                    ops.put(method, operation(method, path, op, item));
                });
                paths.put(path, new PathItem(path, ops));
            });
        }
        String title = api.getInfo() == null ? null : api.getInfo().getTitle();
        String version = api.getInfo() == null ? null : api.getInfo().getVersion();
        return new ApiSpec(title, version, paths);
    }

    private Operation operation(HttpMethod method, String path, io.swagger.v3.oas.models.Operation op,
                                io.swagger.v3.oas.models.PathItem item) {
        Map<String, ResponseDef> responses = new TreeMap<>();
        if (op.getResponses() != null) {
            op.getResponses().forEach((status, raw) -> {
                var r = deref(raw);
                if (r != null) {
                    responses.put(status, new ResponseDef(status, content(r.getContent())));
                }
            });
        }
        return new Operation(method, path, op.getOperationId(), op.getSummary(), op.getDescription(),
                Boolean.TRUE.equals(op.getDeprecated()), parameters(item, op), requestBody(op.getRequestBody()),
                responses, security(op.getSecurity()));
    }

    private List<Parameter> parameters(io.swagger.v3.oas.models.PathItem item, io.swagger.v3.oas.models.Operation op) {
        Map<String, Parameter> byKey = new TreeMap<>();
        for (var list : Arrays.asList(item.getParameters(), op.getParameters())) {
            if (list == null) {
                continue;
            }
            for (var raw : list) {
                var p = deref(raw);
                if (p == null) {
                    continue;
                }
                ParamLocation in = location(p.getIn());
                if (in == null) {
                    warnings.add("Parameter " + p.getName() + " has unsupported location '" + p.getIn() + "'");
                    continue;
                }
                SchemaNode node = SchemaNode.ANY;
                if (p.getSchema() != null) {
                    node = schema(p.getSchema(), new LinkedHashSet<>());
                } else if (p.getContent() != null && !p.getContent().isEmpty()) {
                    node = schema(p.getContent().values().iterator().next().getSchema(), new LinkedHashSet<>());
                }
                boolean required = in == ParamLocation.PATH || Boolean.TRUE.equals(p.getRequired());
                byKey.put(in + ":" + p.getName(), new Parameter(p.getName(), in, required, node));
            }
        }
        return new ArrayList<>(byKey.values());
    }

    private static ParamLocation location(String in) {
        if (in == null) {
            return null;
        }
        try {
            return ParamLocation.valueOf(in.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private RequestBody requestBody(io.swagger.v3.oas.models.parameters.RequestBody raw) {
        var b = deref(raw);
        return b == null ? null : new RequestBody(Boolean.TRUE.equals(b.getRequired()), content(b.getContent()));
    }

    private Map<String, SchemaNode> content(Content c) {
        Map<String, SchemaNode> out = new TreeMap<>();
        if (c != null) {
            c.forEach((mediaType, media) -> out.put(mediaType.split(";")[0].trim().toLowerCase(),
                    schema(media.getSchema(), new LinkedHashSet<>())));
        }
        return out;
    }

    /** Effective security: operation level wins over global. Any empty alternative means "no auth needed". */
    private List<SecurityRequirement> security(List<io.swagger.v3.oas.models.security.SecurityRequirement> opLevel) {
        var source = opLevel != null ? opLevel : api.getSecurity();
        List<SecurityRequirement> out = new ArrayList<>();
        if (source == null) {
            return out;
        }
        for (var req : source) {
            if (req.isEmpty()) {
                return List.of();
            }
            Map<String, Set<String>> schemes = new TreeMap<>();
            req.forEach((name, scopes) -> schemes.put(name, new TreeSet<>(scopes == null ? List.of() : scopes)));
            out.add(new SecurityRequirement(schemes));
        }
        return out;
    }

    // ---- $ref lookups for non-schema components

    private io.swagger.v3.oas.models.parameters.Parameter deref(io.swagger.v3.oas.models.parameters.Parameter p) {
        if (p == null || p.get$ref() == null) {
            return p;
        }
        var map = api.getComponents() == null ? null : api.getComponents().getParameters();
        return lookup(p.get$ref(), "#/components/parameters/", map);
    }

    private io.swagger.v3.oas.models.responses.ApiResponse deref(io.swagger.v3.oas.models.responses.ApiResponse r) {
        if (r == null || r.get$ref() == null) {
            return r;
        }
        var map = api.getComponents() == null ? null : api.getComponents().getResponses();
        return lookup(r.get$ref(), "#/components/responses/", map);
    }

    private io.swagger.v3.oas.models.parameters.RequestBody deref(io.swagger.v3.oas.models.parameters.RequestBody b) {
        if (b == null || b.get$ref() == null) {
            return b;
        }
        var map = api.getComponents() == null ? null : api.getComponents().getRequestBodies();
        return lookup(b.get$ref(), "#/components/requestBodies/", map);
    }

    private <T> T lookup(String ref, String prefix, Map<String, T> map) {
        T found = ref.startsWith(prefix) && map != null ? map.get(ref.substring(prefix.length())) : null;
        if (found == null) {
            warnings.add("Unresolved or unsupported $ref ignored: " + ref);
        }
        return found;
    }

    // ---- schemas

    private SchemaNode schema(Schema s, Set<String> stack) {
        if (s == null) {
            return SchemaNode.ANY;
        }
        String ref = s.get$ref();
        if (ref == null) {
            return inline(s, stack);
        }
        if (!ref.startsWith(SCHEMA_REF)) {
            warnings.add("Unresolved or unsupported $ref ignored: " + ref);
            return SchemaNode.ANY;
        }
        String name = ref.substring(SCHEMA_REF.length());
        Map<String, Schema> all = api.getComponents() == null ? null : api.getComponents().getSchemas();
        Schema target = all == null ? null : all.get(name);
        if (target == null) {
            warnings.add("Unresolved $ref ignored: " + ref);
            return SchemaNode.ANY;
        }
        if (stack.contains(name) || stack.size() >= MAX_REF_DEPTH) {
            cuts++;
            return SchemaNode.RECURSIVE;
        }
        SchemaNode hit = stack.isEmpty() ? fromRoot.get(name) : cache.get(name);
        if (hit != null) {
            return hit;
        }
        int before = cuts;
        boolean root = stack.isEmpty();
        stack.add(name);
        try {
            SchemaNode node = inline(target, stack);
            if (cuts == before) {
                cache.put(name, node);
            }
            if (root) {
                fromRoot.put(name, node);
            }
            return node;
        } finally {
            stack.remove(name);
        }
    }

    private void charge(int entries) {
        work += entries;
        if (work > MAX_SCHEMA_WORK) {
            throw new IllegalStateException("schemas are too large or too interlinked to analyse");
        }
    }

    private SchemaNode inline(Schema s, Set<String> stack) {
        // enum values, required names, properties and members are copied into every node, so they count too
        charge(1 + (s.getEnum() == null ? 0 : s.getEnum().size())
                + (s.getRequired() == null ? 0 : s.getRequired().size())
                + (s.getProperties() == null ? 0 : s.getProperties().size())
                + (s.getAllOf() == null ? 0 : s.getAllOf().size())
                + (s.getOneOf() == null ? 0 : s.getOneOf().size())
                + (s.getAnyOf() == null ? 0 : s.getAnyOf().size()));
        String type = typeOf(s);
        String format = s.getFormat();
        List<String> enums = enumsOf(s);
        SchemaNode items = s.getItems() == null ? null : schema(s.getItems(), stack);
        Constraints constraints = new Constraints(s.getMinimum(), s.getMaximum(), s.getMinLength(),
                s.getMaxLength(), s.getPattern(), s.getMinItems(), s.getMaxItems());
        Map<String, SchemaNode> props = new TreeMap<>();
        Set<String> required = new TreeSet<>();

        // allOf is merged into one node; members first, so the schema's own keywords win.
        if (s.getAllOf() != null) {
            for (Object member : s.getAllOf()) {
                SchemaNode n = schema((Schema) member, stack);
                charge(n.properties().size() + n.required().size());
                props.putAll(n.properties());
                required.addAll(n.required());
                type = type != null ? type : n.type();
                format = format != null ? format : n.format();
                enums = enums.isEmpty() ? n.enumValues() : enums;
                items = items != null ? items : n.items();
                constraints = constraints.isNone() ? n.constraints() : constraints;
            }
        }
        if (s.getProperties() != null) {
            ((Map<String, Schema>) s.getProperties()).forEach((name, sub) -> props.put(name, schema(sub, stack)));
        }
        if (s.getRequired() != null) {
            required.addAll(s.getRequired());
        }
        if (type == null) {
            type = !props.isEmpty() ? "object" : items != null ? "array" : null;
        }
        Object ap = s.getAdditionalProperties();
        Boolean additional = ap instanceof Boolean b ? b : ap != null ? Boolean.TRUE : null;
        return new SchemaNode(type, format, isNullable(s), enums, props, required, items, constraints,
                members(s.getOneOf(), stack), members(s.getAnyOf(), stack), additional,
                s.getDefault() == null ? null : String.valueOf(s.getDefault()), false);
    }

    private List<SchemaNode> members(List<Schema> list, Set<String> stack) {
        List<SchemaNode> out = new ArrayList<>();
        if (list != null) {
            list.forEach(m -> out.add(schema(m, stack)));
        }
        return out;
    }

    private static String typeOf(Schema s) {
        if (s.getType() != null) {
            return s.getType();
        }
        if (s.getTypes() != null) {
            for (Object t : s.getTypes()) {
                if (!"null".equals(t)) {
                    return String.valueOf(t);
                }
            }
        }
        return null;
    }

    private static boolean isNullable(Schema s) {
        return Boolean.TRUE.equals(s.getNullable()) || (s.getTypes() != null && s.getTypes().contains("null"));
    }

    private static List<String> enumsOf(Schema s) {
        if (s.getEnum() == null) {
            return List.of();
        }
        Set<String> sorted = new TreeSet<>();
        for (Object o : s.getEnum()) {
            sorted.add(String.valueOf(o));
        }
        return new ArrayList<>(sorted);
    }
}
