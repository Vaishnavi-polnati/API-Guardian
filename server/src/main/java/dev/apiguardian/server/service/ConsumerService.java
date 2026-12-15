package dev.apiguardian.server.service;

import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.impact.ConsumerUsage;
import dev.apiguardian.core.model.ApiSpec.HttpMethod;
import dev.apiguardian.server.dto.ConsumerRequest;
import dev.apiguardian.server.dto.ConsumerResponse;
import dev.apiguardian.server.dto.MatrixResponse;
import dev.apiguardian.server.dto.UsageRequest;
import dev.apiguardian.server.dto.UsageResponse;
import dev.apiguardian.server.entity.Consumer;
import dev.apiguardian.server.entity.RegisteredUsage;
import dev.apiguardian.server.exception.ApiException;
import dev.apiguardian.server.repository.ConsumerRepository;
import dev.apiguardian.server.repository.ProjectRepository;
import dev.apiguardian.server.repository.RegisteredUsageRepository;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every write takes the project's row lock first: the caps and the duplicate checks then cannot race, and a
 * concurrent identical post just finds the rows the first one wrote. The unique indexes stay as the backstop.
 */
@Service
public class ConsumerService {

    static final int MAX_CONSUMERS = 200;
    static final int MAX_USAGES = 5000;
    static final int MAX_FIELDS = 100;
    static final int MAX_NAME = 120;
    static final int MAX_EMAIL = 200;
    static final int MAX_DESCRIPTION = 2000; // the column is TEXT; this keeps one row small
    static final int MAX_PATH = 300;
    static final int LOCK_TIMEOUT_MS = 5000;

    // one @, no whitespace or control characters; nothing is sent to this address
    private static final Pattern EMAIL = Pattern.compile("[^@\\s\\p{Cntrl}]+@[^@\\s\\p{Cntrl}]+");

    /** {@code created} is false when every requested usage was already registered. */
    public record AddedUsages(boolean created, List<UsageResponse> usages) {
    }

    private final ConsumerRepository consumers;
    private final RegisteredUsageRepository usages;
    private final ProjectRepository projects;
    private final EntityManager em;

    public ConsumerService(ConsumerRepository consumers, RegisteredUsageRepository usages,
                           ProjectRepository projects, EntityManager em) {
        this.consumers = consumers;
        this.usages = usages;
        this.projects = projects;
        this.em = em;
    }

    public Optional<Consumer> find(long consumerId) {
        return consumers.findById(consumerId);
    }

    @Transactional
    public ConsumerResponse create(long projectId, ConsumerRequest request) {
        String name = name(request.name());
        String email = email(request.ownerEmail());
        String description = description(request.description());
        lockProject(projectId);
        if (consumers.existsByProjectIdAndName(projectId, name)) {
            throw nameTaken();
        }
        if (consumers.countByProjectId(projectId) >= MAX_CONSUMERS) {
            throw ApiException.conflict("A project may have at most " + MAX_CONSUMERS + " consumers");
        }
        Consumer consumer = new Consumer(projectId);
        fill(consumer, name, email, description);
        return ConsumerResponse.of(consumers.save(consumer), List.of());
    }

    @Transactional(readOnly = true)
    public List<ConsumerResponse> list(long projectId) {
        projects.findById(projectId).orElseThrow(() -> ApiException.projectNotFound(projectId));
        List<Consumer> all = sorted(projectId);
        Map<Long, List<RegisteredUsage>> byConsumer = all.isEmpty() ? Map.of()
                : usages.findByConsumerIdInOrderByIdAsc(all.stream().map(Consumer::getId).toList()).stream()
                        .collect(Collectors.groupingBy(RegisteredUsage::getConsumerId));
        return all.stream().map(c -> ConsumerResponse.of(c, byConsumer.getOrDefault(c.getId(), List.of()))).toList();
    }

    /** The project's usages as core facts, in one query. */
    @Transactional(readOnly = true)
    public List<ConsumerUsage> coreUsages(long projectId) {
        return usages.findForImpact(projectId).stream()
                .map(r -> new ConsumerUsage((String) r[0], (String) r[1], HttpMethod.valueOf((String) r[2]),
                        (String) r[3], r[4] == null ? null : Direction.valueOf((String) r[4]), (String) r[5]))
                .toList();
    }

    /** Current owners of the named consumers; a consumer deleted since, or without an owner, is left out. */
    @Transactional(readOnly = true)
    public Map<String, String> owners(long projectId, Collection<String> names) {
        Map<String, String> owners = new TreeMap<>();
        if (!names.isEmpty()) {
            consumers.findByProjectIdAndNameIn(projectId, names).stream().filter(c -> c.getOwnerEmail() != null)
                    .forEach(c -> owners.put(c.getName(), c.getOwnerEmail()));
        }
        return owners;
    }

    /** Who uses what, from the registry alone: endpoints by path then method, consumers by name. */
    @Transactional(readOnly = true)
    public MatrixResponse matrix(long projectId) {
        projects.findById(projectId).orElseThrow(() -> ApiException.projectNotFound(projectId));
        List<Consumer> all = sorted(projectId);
        Map<Long, String> names = new HashMap<>();
        all.forEach(c -> names.put(c.getId(), c.getName()));
        // endpoint -> (consumer, direction) -> fields; a whole-endpoint usage (null field) leaves the fields empty
        Map<String, Map<String, Set<String>>> endpoints = new TreeMap<>();
        List<RegisteredUsage> rows = all.isEmpty() ? List.of()
                : usages.findByConsumerIdInOrderByIdAsc(names.keySet());
        for (RegisteredUsage u : rows) {
            Map<String, Set<String>> byConsumer = endpoints
                    .computeIfAbsent(u.getPath() + '\0' + u.getHttpMethod(), k -> new TreeMap<>());
            Set<String> fields = byConsumer.computeIfAbsent(
                    names.get(u.getConsumerId()) + '\0' + (u.getDirection() == null ? "" : u.getDirection()),
                    k -> new TreeSet<>());
            fields.add(u.getFieldPath() == null ? "" : u.getFieldPath());
        }
        List<MatrixResponse.Endpoint> out = new ArrayList<>();
        endpoints.forEach((endpoint, byConsumer) -> {
            int cut = endpoint.indexOf('\0');
            List<MatrixResponse.Use> uses = new ArrayList<>();
            byConsumer.forEach((who, fields) -> {
                int split = who.indexOf('\0');
                String direction = who.substring(split + 1);
                // "" sorts first: its presence means the whole endpoint
                List<String> list = fields.contains("") ? List.of() : List.copyOf(fields);
                uses.add(new MatrixResponse.Use(who.substring(0, split), direction.isEmpty() ? null : direction, list));
            });
            out.add(new MatrixResponse.Endpoint(endpoint.substring(cut + 1), endpoint.substring(0, cut), uses));
        });
        return new MatrixResponse(all.stream().map(c -> new MatrixResponse.Who(c.getId(), c.getName())).toList(),
                out);
    }

    @Transactional
    public ConsumerResponse update(long projectId, long consumerId, ConsumerRequest request) {
        String name = name(request.name());
        String email = email(request.ownerEmail());
        String description = description(request.description());
        lockProject(projectId);
        Consumer consumer = require(projectId, consumerId);
        if (consumers.existsByProjectIdAndNameAndIdNot(projectId, name, consumerId)) {
            throw nameTaken();
        }
        fill(consumer, name, email, description);
        return ConsumerResponse.of(consumers.save(consumer),
                usages.findByConsumerIdInOrderByIdAsc(List.of(consumerId)));
    }

    @Transactional
    public void delete(long projectId, long consumerId) {
        lockProject(projectId);
        consumers.delete(require(projectId, consumerId)); // the usages go with it (ON DELETE CASCADE)
    }

    @Transactional
    public AddedUsages addUsages(long projectId, long consumerId, UsageRequest request) {
        String method = method(request.method());
        String path = path(request.path());
        List<String> fields = fields(request.fields());
        String direction = direction(request.direction());
        if (!fields.isEmpty() && direction == null) {
            throw ApiException.validation("direction is required when fields are given");
        }
        // core matches a whole-endpoint usage in either direction, so a direction here could not be honoured
        if (fields.isEmpty() && direction != null) {
            throw ApiException.validation("direction needs fields; omit it to register the whole endpoint");
        }
        lockProject(projectId);
        require(projectId, consumerId);

        List<RegisteredUsage> wanted = new ArrayList<>();
        if (fields.isEmpty()) {
            wanted.add(new RegisteredUsage(consumerId, method, path, direction, null));
        } else {
            fields.forEach(f -> wanted.add(new RegisteredUsage(consumerId, method, path, direction, f)));
        }
        // rows of this one endpoint only: bounded by the cap below
        List<RegisteredUsage> existing = usages.findByConsumerIdAndHttpMethodAndPath(consumerId, method, path);
        List<RegisteredUsage> result = new ArrayList<>();
        List<RegisteredUsage> fresh = new ArrayList<>();
        for (RegisteredUsage w : wanted) {
            RegisteredUsage found = existing.stream().filter(e -> Objects.equals(e.getDirection(), w.getDirection())
                    && Objects.equals(e.getFieldPath(), w.getFieldPath())).findFirst().orElse(null);
            result.add(found != null ? found : w);
            if (found == null) {
                fresh.add(w);
            }
        }
        if (!fresh.isEmpty()) {
            if (usages.countByProject(projectId) + fresh.size() > MAX_USAGES) {
                throw ApiException.conflict("A project may have at most " + MAX_USAGES + " registered usages");
            }
            usages.saveAll(fresh); // saveAll fills the ids in the same instances held by result
        }
        return new AddedUsages(!fresh.isEmpty(), result.stream().map(UsageResponse::of).toList());
    }

    @Transactional
    public void deleteUsage(long projectId, long consumerId, long usageId) {
        lockProject(projectId);
        require(projectId, consumerId);
        if (usages.deleteByIdAndConsumerId(usageId, consumerId) == 0) {
            throw ApiException.notFound("Usage " + usageId + " does not exist for this consumer");
        }
    }

    /**
     * FOR NO KEY UPDATE (what Hibernate renders for PESSIMISTIC_WRITE on PostgreSQL): inserts of spec versions,
     * runs and keys only take FOR KEY SHARE on the row, so they never wait for a registry write.
     */
    /** Java's string order, the same as the matrix uses per endpoint (the database collation may differ). */
    private List<Consumer> sorted(long projectId) {
        return consumers.findByProjectIdOrderByNameAscIdAsc(projectId).stream()
                .sorted(java.util.Comparator.comparing(Consumer::getName).thenComparing(Consumer::getId)).toList();
    }

    private void lockProject(long projectId) {
        // transaction-local: a writer queued behind another gives up instead of holding a connection forever
        em.createNativeQuery("select set_config('lock_timeout', :ms, true)")
                .setParameter("ms", LOCK_TIMEOUT_MS + "").getSingleResult();
        try {
            projects.lockById(projectId).orElseThrow(() -> ApiException.projectNotFound(projectId));
        } catch (PessimisticLockingFailureException e) {
            throw ApiException.registryBusy();
        }
    }

    // read after the lock, so a consumer deleted meanwhile is a 404
    private Consumer require(long projectId, long consumerId) {
        return consumers.findByIdAndProjectId(consumerId, projectId)
                .orElseThrow(() -> ApiException.notFound("Consumer " + consumerId + " does not exist"));
    }

    private static void fill(Consumer consumer, String name, String email, String description) {
        consumer.setName(name);
        consumer.setOwnerEmail(email);
        consumer.setDescription(description);
    }

    private static ApiException nameTaken() {
        return ApiException.conflict("A consumer with that name already exists in this project");
    }

    // a comma would break the comma-joined affected_consumers text
    static String name(String value) {
        String name = value == null ? "" : strip(value);
        if (name.isEmpty() || name.length() > MAX_NAME) {
            throw ApiException.validation("name must be 1 to " + MAX_NAME + " characters");
        }
        // invisible and look-alike characters would let "x" and "x<U+200B>" be two consumers
        if (name.indexOf(',') >= 0 || name.codePoints().anyMatch(ConsumerService::forbiddenInName)) {
            throw ApiException.validation("name must not contain a comma, control, invisible or separator characters");
        }
        return name;
    }

    /** Unicode-aware trim: String.trim only removes characters up to U+0020. */
    private static String strip(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && blank(value.charAt(start))) {
            start++;
        }
        while (end > start && blank(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    // line and paragraph separators are refused, not trimmed (see forbiddenInName)
    private static boolean blank(char c) {
        return (Character.isWhitespace(c) || Character.isSpaceChar(c)) && Character.getType(c) != Character.LINE_SEPARATOR
                && Character.getType(c) != Character.PARAGRAPH_SEPARATOR;
    }

    private static boolean forbiddenInName(int cp) {
        int type = Character.getType(cp);
        return type == Character.CONTROL || type == Character.FORMAT || type == Character.LINE_SEPARATOR
                || type == Character.PARAGRAPH_SEPARATOR || type == Character.SURROGATE
                || (type == Character.SPACE_SEPARATOR && cp != ' ');
    }

    static String email(String value) {
        SpecVersionService.check("ownerEmail", value, MAX_EMAIL);
        if (value != null && !EMAIL.matcher(value).matches()) {
            throw ApiException.validation("ownerEmail must look like name@host");
        }
        // it is printed in reports: no terminal escapes, bidi or invisible characters
        if (value != null && value.codePoints().anyMatch(ConsumerService::forbiddenInName)) {
            throw ApiException.validation("ownerEmail must not contain control, invisible or separator characters");
        }
        return value;
    }

    static String description(String value) {
        SpecVersionService.check("description", value, MAX_DESCRIPTION);
        return value;
    }

    static String method(String value) {
        try {
            return HttpMethod.valueOf(value == null ? "" : value.trim().toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException e) {
            throw ApiException.validation("method must be one of " + java.util.Arrays.toString(HttpMethod.values()));
        }
    }

    static String path(String value) {
        SpecVersionService.check("path", value, MAX_PATH);
        if (value == null || !value.startsWith("/")) {
            throw ApiException.validation("path must start with /");
        }
        return value;
    }

    static String direction(String value) {
        if (value == null) {
            return null;
        }
        String direction = value.trim().toUpperCase(Locale.ROOT);
        if (!direction.equals("REQUEST") && !direction.equals("RESPONSE")) {
            throw ApiException.validation("direction must be REQUEST or RESPONSE");
        }
        return direction;
    }

    /** Distinct, in request order; null or empty means a whole-endpoint usage. */
    static List<String> fields(List<String> value) {
        if (value == null) {
            return List.of();
        }
        if (value.size() > MAX_FIELDS) {
            throw ApiException.validation("at most " + MAX_FIELDS + " fields per request");
        }
        Set<String> out = new LinkedHashSet<>();
        for (String field : value) {
            if (field == null || field.isBlank()) {
                throw ApiException.validation("fields must not be blank");
            }
            SpecVersionService.check("field", field, MAX_PATH);
            out.add(field);
        }
        return List.copyOf(out);
    }
}
