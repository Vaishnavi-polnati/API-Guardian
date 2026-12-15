package dev.apiguardian.server.controller;

import dev.apiguardian.server.dto.ConsumerRequest;
import dev.apiguardian.server.dto.ConsumerResponse;
import dev.apiguardian.server.dto.MatrixResponse;
import dev.apiguardian.server.dto.UsageRequest;
import dev.apiguardian.server.dto.UsageResponse;
import dev.apiguardian.server.entity.Consumer;
import dev.apiguardian.server.exception.ApiException;
import dev.apiguardian.server.security.Access;
import dev.apiguardian.server.service.ConsumerService;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ConsumerController {

    private final ConsumerService consumers;
    private final Access access;

    public ConsumerController(ConsumerService consumers, Access access) {
        this.consumers = consumers;
        this.access = access;
    }

    @PostMapping("/projects/{id}/consumers")
    @ResponseStatus(HttpStatus.CREATED)
    public ConsumerResponse create(@PathVariable long id, @RequestBody ConsumerRequest request) {
        access.requireProject(id);
        return consumers.create(id, request);
    }

    @GetMapping("/projects/{id}/consumers")
    public List<ConsumerResponse> list(@PathVariable long id) {
        access.requireProject(id);
        return consumers.list(id);
    }

    @GetMapping("/projects/{id}/consumers/matrix")
    public MatrixResponse matrix(@PathVariable long id) {
        access.requireProject(id);
        return consumers.matrix(id);
    }

    @PutMapping("/consumers/{cid}")
    public ConsumerResponse update(@PathVariable long cid, @RequestBody ConsumerRequest request) {
        return consumers.update(visible(cid).getProjectId(), cid, request);
    }

    @DeleteMapping("/consumers/{cid}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long cid) {
        consumers.delete(visible(cid).getProjectId(), cid);
    }

    @PostMapping("/consumers/{cid}/usages")
    public ResponseEntity<List<UsageResponse>> addUsages(@PathVariable long cid, @RequestBody UsageRequest request) {
        ConsumerService.AddedUsages added = consumers.addUsages(visible(cid).getProjectId(), cid, request);
        return ResponseEntity.status(added.created() ? HttpStatus.CREATED : HttpStatus.OK).body(added.usages());
    }

    @DeleteMapping("/consumers/{cid}/usages/{uid}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteUsage(@PathVariable long cid, @PathVariable long uid) {
        consumers.deleteUsage(visible(cid).getProjectId(), cid, uid);
    }

    /** A consumer the caller may not see looks exactly like one that does not exist. */
    private Consumer visible(long cid) {
        return consumers.find(cid).filter(c -> access.canSee(c.getProjectId()))
                .orElseThrow(() -> ApiException.notFound("Consumer " + cid + " does not exist"));
    }
}
