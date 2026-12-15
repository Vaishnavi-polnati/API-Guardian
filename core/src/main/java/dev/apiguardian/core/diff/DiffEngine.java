package dev.apiguardian.core.diff;

import dev.apiguardian.core.change.ChangeType;
import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.change.RawChange;
import dev.apiguardian.core.model.ApiSpec;
import dev.apiguardian.core.model.ApiSpec.Constraints;
import dev.apiguardian.core.model.ApiSpec.HttpMethod;
import dev.apiguardian.core.model.ApiSpec.Operation;
import dev.apiguardian.core.model.ApiSpec.Parameter;
import dev.apiguardian.core.model.ApiSpec.PathItem;
import dev.apiguardian.core.model.ApiSpec.RequestBody;
import dev.apiguardian.core.model.ApiSpec.ResponseDef;
import dev.apiguardian.core.model.ApiSpec.SchemaNode;
import dev.apiguardian.core.model.ApiSpec.SecurityRequirement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Recursive tree comparison of two specs. Emits neutral facts only; severity is decided by the rule engine.
 * Output is sorted so reports are deterministic.
 */
public final class DiffEngine {

    /** Shared schemas unfold exponentially, so a few KB of spec can ask for billions of steps and changes. */
    private static final int MAX_VISITS = 1_000_000;
    private static final int MAX_CHANGES = 100_000;
    /** Names are repeated in every change below them. */
    private static final long MAX_CHANGE_CHARS = 50_000_000;

    public static final class TooLargeException extends RuntimeException {
        private TooLargeException(String what) {
            super("the comparison is too large: " + what);
        }
    }

    private final int maxVisits;
    private final int maxChanges;

    public DiffEngine() {
        this(MAX_VISITS, MAX_CHANGES);
    }

    DiffEngine(int maxVisits, int maxChanges) {
        this.maxVisits = maxVisits;
        this.maxChanges = maxChanges;
    }

    private static final Comparator<RawChange> ORDER = Comparator
            .comparing((RawChange c) -> Objects.toString(c.path(), ""))
            .thenComparing(c -> c.method() == null ? -1 : c.method().ordinal())
            .thenComparing(c -> Objects.toString(c.location(), ""))
            .thenComparing(c -> Objects.toString(c.fieldPath(), ""))
            .thenComparing(c -> c.type().ordinal())
            .thenComparing(c -> Objects.toString(c.subject(), ""))
            .thenComparing(c -> Objects.toString(c.oldValue(), ""))
            .thenComparing(c -> Objects.toString(c.newValue(), ""));

    public List<RawChange> diff(ApiSpec base, ApiSpec head) {
        Run run = new Run();
        try {
            run.paths(base.paths(), head.paths());
        } catch (StackOverflowError e) {
            throw new TooLargeException("the schemas are nested too deeply");
        }
        run.out.sort(ORDER);
        return run.out;
    }

    private final class Run {
        final List<RawChange> out = new ArrayList<>();
        HttpMethod method;
        String path;
        long visits;
        long chars;
        // SchemaNode's own equals and hashCode re-walk shared children, so structure is compared by id instead
        final Map<SchemaNode, Integer> ids = new IdentityHashMap<>();
        final Map<List<Object>, Integer> structures = new HashMap<>();
        /** Schema pairs already walked that reported nothing. */
        final Set<Pair> unchanged = new HashSet<>();
        /** What a pair reports about itself (not its children), so a revisit replays it instead of scanning lists. */
        final Map<Pair, Own> own = new HashMap<>();
        List<Own.Fact> recording;

        record Pair(int base, int head, Direction dir) {}

        record Own(List<Fact> facts, boolean descend) {
            record Fact(ChangeType type, String oldV, String newV, String subject) {}
        }

        int id(SchemaNode n) {
            Integer known = ids.get(n);
            if (known != null) {
                return known;
            }
            Map<String, Integer> properties = new HashMap<>();
            n.properties().forEach((name, p) -> properties.put(name, id(p)));
            SchemaNode own = new SchemaNode(n.type(), n.format(), n.nullable(), n.enumValues(), null, n.required(),
                    null, n.constraints(), null, null, n.additionalProperties(), n.defaultValue(), n.recursive());
            List<Object> structure = Arrays.asList(own, properties, n.items() == null ? null : id(n.items()),
                    n.oneOf().stream().map(this::id).toList(), n.anyOf().stream().map(this::id).toList());
            int id = structures.computeIfAbsent(structure, k -> structures.size());
            ids.put(n, id);
            return id;
        }

        void visit(long steps) {
            visits += steps;
            if (visits > maxVisits) {
                throw new TooLargeException("the schemas need too many comparison steps");
            }
        }

        void emit(ChangeType type, Direction dir, String location, String fieldPath, String oldV, String newV,
                  String subject) {
            if (recording != null) {
                recording.add(new Own.Fact(type, oldV, newV, subject));
            }
            chars += length(path) + length(location) + length(fieldPath) + length(oldV) + length(newV);
            if (out.size() >= maxChanges) {
                throw new TooLargeException("it produces too many changes");
            }
            if (chars > MAX_CHANGE_CHARS) {
                throw new TooLargeException("the changes would be too long to report");
            }
            out.add(new RawChange(type, dir, method, path, location, fieldPath, oldV, newV, subject));
        }

        static int length(String s) {
            return s == null ? 0 : s.length();
        }

        void paths(Map<String, PathItem> base, Map<String, PathItem> head) {
            for (String p : new TreeSet<>(union(base.keySet(), head.keySet()))) {
                path = p;
                method = null;
                PathItem b = base.get(p);
                PathItem h = head.get(p);
                if (h == null) {
                    emit(ChangeType.PATH_REMOVED, Direction.NONE, "path", null, p, null, null);
                } else if (b == null) {
                    emit(ChangeType.PATH_ADDED, Direction.NONE, "path", null, null, p, null);
                } else {
                    operations(b.operations(), h.operations());
                }
            }
        }

        void operations(Map<HttpMethod, Operation> base, Map<HttpMethod, Operation> head) {
            Set<HttpMethod> all = EnumSet.noneOf(HttpMethod.class);
            all.addAll(base.keySet());
            all.addAll(head.keySet());
            for (HttpMethod m : all) {
                method = m;
                Operation b = base.get(m);
                Operation h = head.get(m);
                if (h == null) {
                    emit(ChangeType.OPERATION_REMOVED, Direction.NONE, "operation", null, m.name(), null, null);
                } else if (b == null) {
                    emit(ChangeType.OPERATION_ADDED, Direction.NONE, "operation", null, null, m.name(), null);
                } else {
                    operation(b, h);
                }
            }
        }

        void operation(Operation b, Operation h) {
            if (!b.deprecated() && h.deprecated()) {
                emit(ChangeType.OPERATION_DEPRECATED, Direction.NONE, "operation", null, null, null, null);
            } else if (b.deprecated() && !h.deprecated()) {
                emit(ChangeType.OPERATION_UNDEPRECATED, Direction.NONE, "operation", null, null, null, null);
            }
            if (b.operationId() != null && !b.operationId().equals(h.operationId())) {
                emit(ChangeType.OPERATION_ID_CHANGED, Direction.NONE, "operation", null, b.operationId(),
                        h.operationId(), null);
            }
            if (!Objects.equals(b.summary(), h.summary())) {
                emit(ChangeType.DOC_CHANGED, Direction.NONE, "operation", null, b.summary(), h.summary(), "summary");
            }
            if (!Objects.equals(b.description(), h.description())) {
                emit(ChangeType.DOC_CHANGED, Direction.NONE, "operation", null, b.description(), h.description(),
                        "description");
            }
            parameters(b.parameters(), h.parameters());
            requestBody(b.requestBody(), h.requestBody());
            responses(b.responses(), h.responses());
            security(b.security(), h.security());
        }

        // ---- parameters

        void parameters(List<Parameter> base, List<Parameter> head) {
            Map<String, Parameter> bm = new TreeMap<>();
            Map<String, Parameter> hm = new TreeMap<>();
            base.forEach(p -> bm.put(p.in() + ":" + p.name(), p));
            head.forEach(p -> hm.put(p.in() + ":" + p.name(), p));
            List<Parameter> removed = new ArrayList<>();
            List<Parameter> added = new ArrayList<>();
            visit(bm.size() + hm.size());
            for (String key : new TreeSet<>(union(bm.keySet(), hm.keySet()))) {
                Parameter b = bm.get(key);
                Parameter h = hm.get(key);
                if (h == null) {
                    removed.add(b);
                } else if (b == null) {
                    added.add(h);
                } else {
                    String loc = paramLocation(h);
                    if (!b.required() && h.required()) {
                        emit(ChangeType.PARAM_BECAME_REQUIRED, Direction.REQUEST, loc, h.name(), null, null, null);
                    } else if (b.required() && !h.required()) {
                        emit(ChangeType.PARAM_BECAME_OPTIONAL, Direction.REQUEST, loc, h.name(), null, null, null);
                    }
                    schema(b.schema(), h.schema(), Direction.REQUEST, loc, h.name());
                }
            }
            visit((long) removed.size() * added.size()); // each removed one looks for a moved partner
            for (Parameter r : removed) {
                Parameter moved = added.stream().filter(a -> a.name().equals(r.name())).findFirst().orElse(null);
                if (moved != null) {
                    added.remove(moved);
                    emit(ChangeType.PARAM_LOCATION_CHANGED, Direction.REQUEST, paramLocation(moved), r.name(),
                            r.in().name().toLowerCase(), moved.in().name().toLowerCase(), null);
                } else {
                    emit(ChangeType.PARAM_REMOVED, Direction.REQUEST, paramLocation(r), r.name(), null, null, null);
                }
            }
            for (Parameter a : added) {
                emit(a.required() ? ChangeType.PARAM_ADDED_REQUIRED : ChangeType.PARAM_ADDED_OPTIONAL,
                        Direction.REQUEST, paramLocation(a), a.name(), null, null, null);
            }
        }

        static String paramLocation(Parameter p) {
            return "parameter." + p.in().name().toLowerCase() + "." + p.name();
        }

        // ---- body and responses

        void requestBody(RequestBody b, RequestBody h) {
            if (b == null && h == null) {
                return;
            }
            if (b == null) {
                emit(h.required() ? ChangeType.REQUEST_BODY_ADDED_REQUIRED : ChangeType.REQUEST_BODY_ADDED,
                        Direction.REQUEST, "request", null, null, null, null);
            } else if (h == null) {
                emit(ChangeType.REQUEST_BODY_REMOVED, Direction.REQUEST, "request", null, null, null, null);
            } else {
                if (!b.required() && h.required()) {
                    emit(ChangeType.REQUEST_BODY_BECAME_REQUIRED, Direction.REQUEST, "request", null, null, null, null);
                } else if (b.required() && !h.required()) {
                    emit(ChangeType.REQUEST_BODY_BECAME_OPTIONAL, Direction.REQUEST, "request", null, null, null, null);
                }
                content(b.content(), h.content(), Direction.REQUEST, "request");
            }
        }

        void responses(Map<String, ResponseDef> base, Map<String, ResponseDef> head) {
            for (String status : new TreeSet<>(union(base.keySet(), head.keySet()))) {
                ResponseDef b = base.get(status);
                ResponseDef h = head.get(status);
                String loc = "response." + status;
                if (h == null) {
                    emit(status.startsWith("2") ? ChangeType.RESPONSE_SUCCESS_STATUS_REMOVED
                            : ChangeType.RESPONSE_STATUS_REMOVED, Direction.RESPONSE, loc, null, status, null, null);
                } else if (b == null) {
                    emit(ChangeType.RESPONSE_STATUS_ADDED, Direction.RESPONSE, loc, null, null, status, null);
                } else {
                    content(b.content(), h.content(), Direction.RESPONSE, loc);
                }
            }
        }

        void content(Map<String, SchemaNode> base, Map<String, SchemaNode> head, Direction dir, String prefix) {
            for (String mt : new TreeSet<>(union(base.keySet(), head.keySet()))) {
                SchemaNode b = base.get(mt);
                SchemaNode h = head.get(mt);
                String loc = prefix + "." + mt;
                if (h == null) {
                    emit(ChangeType.MEDIA_TYPE_REMOVED, dir, loc, null, mt, null, null);
                } else if (b == null) {
                    emit(ChangeType.MEDIA_TYPE_ADDED, dir, loc, null, null, mt, null);
                } else {
                    schema(b, h, dir, loc, "");
                }
            }
        }

        // ---- security (effective, per operation)

        void security(List<SecurityRequirement> base, List<SecurityRequirement> head) {
            Map<String, Set<String>> bs = flatten(base);
            Map<String, Set<String>> hs = flatten(head);
            for (String scheme : new TreeSet<>(union(bs.keySet(), hs.keySet()))) {
                Set<String> b = bs.get(scheme);
                Set<String> h = hs.get(scheme);
                if (b == null) {
                    emit(ChangeType.SECURITY_REQUIREMENT_ADDED, Direction.NONE, "security", scheme, null, scheme, null);
                } else if (h == null) {
                    emit(ChangeType.SECURITY_REQUIREMENT_REMOVED, Direction.NONE, "security", scheme, scheme, null, null);
                } else {
                    for (String scope : new TreeSet<>(h)) {
                        if (!b.contains(scope)) {
                            emit(ChangeType.SECURITY_SCOPE_ADDED, Direction.NONE, "security", scheme, null, scope, null);
                        }
                    }
                }
            }
        }

        static Map<String, Set<String>> flatten(List<SecurityRequirement> reqs) {
            Map<String, Set<String>> all = new TreeMap<>();
            reqs.forEach(r -> r.schemes().forEach((k, v) -> all.computeIfAbsent(k, x -> new TreeSet<>()).addAll(v)));
            return all;
        }

        // ---- schemas

        void schema(SchemaNode b, SchemaNode h, Direction dir, String loc, String fp) {
            // shortcut: recursive cut-off points are not compared; upgrade by diffing the referenced schemas
            if (b.recursive() || h.recursive()) {
                return;
            }
            visit(1);
            // what is reported depends only on the two structures and the direction, never on where they are
            Pair pair = new Pair(id(b), id(h), dir);
            if (unchanged.contains(pair)) {
                return;
            }
            int before = out.size();
            Own known = own.get(pair);
            if (known == null) {
                // the lists are scanned once per pair, whatever number of places use it
                visit(b.enumValues().size() + h.enumValues().size() + b.oneOf().size() + h.oneOf().size()
                        + b.anyOf().size() + h.anyOf().size());
                recording = new ArrayList<>();
                boolean descend = compareOwn(b, h, dir, loc, fp);
                known = new Own(recording, descend);
                recording = null;
                own.put(pair, known);
            } else {
                for (Own.Fact f : known.facts()) {
                    emit(f.type(), dir, loc, fp, f.oldV(), f.newV(), f.subject());
                }
            }
            if (known.descend()) {
                properties(b, h, dir, loc, fp);
                if (b.items() != null || h.items() != null) {
                    schema(b.items() == null ? SchemaNode.ANY : b.items(), h.items() == null ? SchemaNode.ANY : h.items(),
                            dir, loc, fp + "[]");
                }
            }
            if (out.size() == before) {
                unchanged.add(pair);
            }
        }

        /** Everything about this pair except its properties and items; false when those must not be compared. */
        boolean compareOwn(SchemaNode b, SchemaNode h, Direction dir, String loc, String fp) {
            if (!Objects.equals(b.type(), h.type())) {
                boolean widenedToAny = h.type() == null && dir == Direction.REQUEST;
                boolean narrowedFromAny = b.type() == null && dir == Direction.RESPONSE;
                if (!widenedToAny && !narrowedFromAny) {
                    emit(ChangeType.TYPE_CHANGED, dir, loc, fp, b.type(), h.type(), null);
                }
                return false;
            }
            if (!Objects.equals(b.format(), h.format())) {
                emit(ChangeType.FORMAT_CHANGED, dir, loc, fp, b.format(), h.format(), null);
            }
            if (b.nullable() != h.nullable()) {
                emit(h.nullable() ? ChangeType.NULLABLE_ADDED : ChangeType.NULLABLE_REMOVED, dir, loc, fp, null, null, null);
            }
            if (!Objects.equals(b.defaultValue(), h.defaultValue())) {
                emit(ChangeType.DEFAULT_CHANGED, dir, loc, fp, b.defaultValue(), h.defaultValue(), null);
            }
            enums(b, h, dir, loc, fp);
            constraints(b.constraints(), h.constraints(), dir, loc, fp);
            composition("oneOf", b.oneOf(), h.oneOf(), dir, loc, fp);
            composition("anyOf", b.anyOf(), h.anyOf(), dir, loc, fp);
            return true;
        }

        void enums(SchemaNode b, SchemaNode h, Direction dir, String loc, String fp) {
            if (b.enumValues().isEmpty() && !h.enumValues().isEmpty()) {
                emit(ChangeType.CONSTRAINT_TIGHTENED, dir, loc, fp, null, h.enumValues().toString(), "enum");
            } else if (!b.enumValues().isEmpty() && h.enumValues().isEmpty()) {
                emit(ChangeType.CONSTRAINT_LOOSENED, dir, loc, fp, b.enumValues().toString(), null, "enum");
            } else {
                Set<String> old = new HashSet<>(b.enumValues());
                Set<String> current = new HashSet<>(h.enumValues());
                for (String v : h.enumValues()) {
                    if (!old.contains(v)) {
                        emit(ChangeType.ENUM_VALUE_ADDED, dir, loc, fp, null, v, null);
                    }
                }
                for (String v : b.enumValues()) {
                    if (!current.contains(v)) {
                        emit(ChangeType.ENUM_VALUE_REMOVED, dir, loc, fp, v, null, null);
                    }
                }
            }
        }

        void constraints(Constraints b, Constraints h, Direction dir, String loc, String fp) {
            bound("minimum", b.minimum(), h.minimum(), true, dir, loc, fp);
            bound("maximum", b.maximum(), h.maximum(), false, dir, loc, fp);
            bound("minLength", b.minLength(), h.minLength(), true, dir, loc, fp);
            bound("maxLength", b.maxLength(), h.maxLength(), false, dir, loc, fp);
            bound("minItems", b.minItems(), h.minItems(), true, dir, loc, fp);
            bound("maxItems", b.maxItems(), h.maxItems(), false, dir, loc, fp);
            if (!Objects.equals(b.pattern(), h.pattern())) {
                // a changed pattern cannot be compared, so it counts as tightened (conservative)
                emit(h.pattern() == null ? ChangeType.CONSTRAINT_LOOSENED : ChangeType.CONSTRAINT_TIGHTENED, dir, loc,
                        fp, b.pattern(), h.pattern(), "pattern");
            }
        }

        <T extends Comparable<T>> void bound(String name, T b, T h, boolean higherIsTighter, Direction dir,
                                             String loc, String fp) {
            if (b == null && h == null || b != null && h != null && b.compareTo(h) == 0) {
                return;
            }
            boolean tightened;
            if (b == null) {
                tightened = true;
            } else if (h == null) {
                tightened = false;
            } else {
                int cmp = h.compareTo(b);
                tightened = higherIsTighter ? cmp > 0 : cmp < 0;
            }
            emit(tightened ? ChangeType.CONSTRAINT_TIGHTENED : ChangeType.CONSTRAINT_LOOSENED, dir, loc, fp,
                    Objects.toString(b, null), Objects.toString(h, null), name);
        }

        void composition(String keyword, List<SchemaNode> base, List<SchemaNode> head, Direction dir, String loc,
                         String fp) {
            Map<Integer, Integer> counts = new HashMap<>();
            base.forEach(n -> counts.merge(id(n), 1, Integer::sum));
            for (SchemaNode n : head) {
                if (counts.merge(id(n), -1, Integer::sum) < 0) {
                    emit(ChangeType.COMPOSITION_MEMBER_ADDED, dir, loc, fp, null, describe(n), keyword);
                }
            }
            Map<Integer, Integer> headCounts = new HashMap<>();
            head.forEach(n -> headCounts.merge(id(n), 1, Integer::sum));
            for (SchemaNode n : base) {
                if (headCounts.merge(id(n), -1, Integer::sum) < 0) {
                    emit(ChangeType.COMPOSITION_MEMBER_REMOVED, dir, loc, fp, describe(n), null, keyword);
                }
            }
        }

        static String describe(SchemaNode n) {
            return n.properties().isEmpty() ? String.valueOf(n.type()) : n.type() + n.properties().keySet();
        }

        void properties(SchemaNode b, SchemaNode h, Direction dir, String loc, String fp) {
            // charged here as well: a cut-off child returns from schema() before it is counted
            visit(b.properties().size() + h.properties().size());
            for (String name : new TreeSet<>(union(b.properties().keySet(), h.properties().keySet()))) {
                SchemaNode bp = b.properties().get(name);
                SchemaNode hp = h.properties().get(name);
                String child = fp.isEmpty() ? name : fp + "." + name;
                if (hp == null) {
                    boolean strict = Boolean.FALSE.equals(h.additionalProperties());
                    emit(strict ? ChangeType.PROPERTY_REMOVED_STRICT : ChangeType.PROPERTY_REMOVED, dir, loc, child,
                            bp.type(), null, null);
                } else if (bp == null) {
                    emit(h.required().contains(name) ? ChangeType.PROPERTY_ADDED_REQUIRED
                            : ChangeType.PROPERTY_ADDED_OPTIONAL, dir, loc, child, null, hp.type(), null);
                } else {
                    boolean wasRequired = b.required().contains(name);
                    boolean isRequired = h.required().contains(name);
                    if (!wasRequired && isRequired) {
                        emit(ChangeType.PROPERTY_BECAME_REQUIRED, dir, loc, child, null, null, null);
                    } else if (wasRequired && !isRequired) {
                        emit(ChangeType.PROPERTY_BECAME_OPTIONAL, dir, loc, child, null, null, null);
                    }
                    schema(bp, hp, dir, loc, child);
                }
            }
        }

        static <T> Set<T> union(Set<T> a, Set<T> b) {
            Set<T> all = new LinkedHashSet<>(a);
            all.addAll(b);
            return all;
        }
    }
}
