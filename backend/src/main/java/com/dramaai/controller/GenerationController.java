package com.dramaai.controller;

import com.dramaai.async.AsyncGeneration;
import com.dramaai.dto.Result;
import com.dramaai.workflow.GenerationWorkflow;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}")
@RequiredArgsConstructor
public class GenerationController {
    private static final String INVALID_ID = "路径 ID 必须是正整数";
    private final GenerationWorkflow workflow;
    private final ObjectProvider<AsyncGeneration> async;

    @PostMapping("/video/generate")
    public ResponseEntity<Result<?>> generate(@PathVariable @Positive(message = INVALID_ID) long projectId) {
        var service = async.getIfAvailable();
        return service == null ? ResponseEntity.ok(Result.success(workflow.generateVideo(projectId)))
                : ResponseEntity.accepted().body(Result.success(service.submit(projectId, null)));
    }

    @PostMapping("/shots/{shotId}/retry")
    public ResponseEntity<Result<?>> retry(@PathVariable @Positive(message = INVALID_ID) long projectId,
                                            @PathVariable @Positive(message = INVALID_ID) long shotId) {
        var service = async.getIfAvailable();
        return service == null ? ResponseEntity.ok(Result.success(workflow.retryShot(projectId, shotId)))
                : ResponseEntity.accepted().body(Result.success(service.submit(projectId, shotId)));
    }
}
