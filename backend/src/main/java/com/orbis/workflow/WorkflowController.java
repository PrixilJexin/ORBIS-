package com.orbis.workflow;

import com.orbis.workflow.WorkflowDtos.*;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class WorkflowController {
    private final WorkflowService service;

    public WorkflowController(WorkflowService service) { this.service = service; }

    @GetMapping("/workflow/definitions") DefinitionsView definitions(@RequestParam WorkflowEntity entityType) { return service.getDefinitions(entityType); }

    @PutMapping("/workflow/definitions") DefinitionsView replace(@Valid @RequestBody DefinitionsRequest r) { return service.replaceDefinitions(r); }

    @GetMapping("/approvals/inbox") List<InboxItem> inbox() { return service.inbox(); }

    @GetMapping("/approvals/instances") List<InstanceView> history(@RequestParam WorkflowEntity entityType, @RequestParam UUID entityId) { return service.history(entityType, entityId); }

    @PostMapping("/approvals/{taskId}/approve")
    InstanceView approve(@PathVariable UUID taskId, @Valid @RequestBody(required = false) DecisionRequest r) { return service.approve(taskId, r == null ? null : r.comment()); }

    @PostMapping("/approvals/{taskId}/reject")
    InstanceView reject(@PathVariable UUID taskId, @Valid @RequestBody(required = false) DecisionRequest r) { return service.reject(taskId, r == null ? null : r.comment()); }

    @PostMapping("/approvals/{taskId}/request-info")
    InstanceView requestInfo(@PathVariable UUID taskId, @Valid @RequestBody(required = false) DecisionRequest r) { return service.requestInfo(taskId, r == null ? null : r.comment()); }

    @PostMapping("/approvals/{taskId}/delegate")
    InstanceView delegate(@PathVariable UUID taskId, @Valid @RequestBody DelegateRequest r) { return service.delegate(taskId, r.userId()); }
}
