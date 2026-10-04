package com.candor.task;

import java.util.List;
import java.util.UUID;

import com.candor.security.AuthenticatedUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Polling endpoints for AI tasks started elsewhere (analysis, cover letter, job-ad reading). */
@RestController
@RequestMapping("/api/tasks")
class AiTaskController {

    private final AiTaskService tasks;

    AiTaskController(AiTaskService tasks) {
        this.tasks = tasks;
    }

    @GetMapping
    List<AiTaskView> active(@AuthenticationPrincipal AuthenticatedUser user) {
        return tasks.active(user.id());
    }

    @GetMapping("/usage")
    AiTaskService.UsageView usage(@AuthenticationPrincipal AuthenticatedUser user) {
        return tasks.usage(user.id());
    }

    @GetMapping("/{id}")
    AiTaskView get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return tasks.get(user.id(), id);
    }

    @PostMapping("/{id}/cancel")
    AiTaskView cancel(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return tasks.cancel(user.id(), id);
    }
}
