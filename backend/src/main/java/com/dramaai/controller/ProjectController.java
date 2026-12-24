package com.dramaai.controller;

import com.dramaai.dto.CreateProjectRequest;
import com.dramaai.dto.ProjectResponse;
import com.dramaai.dto.Result;
import com.dramaai.dto.ShotResponse;
import com.dramaai.dto.StepMetrics;
import com.dramaai.dto.TaskLogResponse;
import com.dramaai.dto.UpdateAnchorsRequest;
import com.dramaai.dto.UpdateShotRequest;
import com.dramaai.service.ProjectService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/projects")
@RequiredArgsConstructor
public class ProjectController {
    private static final String INVALID_ID = "路径 ID 必须是正整数";

    private final ProjectService projectService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Result<ProjectResponse> create(@Valid @RequestBody CreateProjectRequest request) {
        return Result.success(projectService.create(request));
    }

    @GetMapping("/{id}")
    public Result<ProjectResponse> get(@PathVariable @Positive(message = INVALID_ID) long id) {
        return Result.success(projectService.get(id));
    }

    @PutMapping("/{projectId}/shots/{shotId}")
    public Result<ShotResponse> updateShot(@PathVariable @Positive(message = INVALID_ID) long projectId,
                                          @PathVariable @Positive(message = INVALID_ID) long shotId,
                                          @Valid @RequestBody UpdateShotRequest request) {
        return Result.success(projectService.updateShot(projectId, shotId, request));
    }

    @PutMapping("/{projectId}/anchors")
    public Result<ProjectResponse> updateAnchors(@PathVariable @Positive(message = INVALID_ID) long projectId,
                                                 @RequestBody UpdateAnchorsRequest request) {
        return Result.success(projectService.updateAnchors(projectId, request));
    }

    @GetMapping("/{projectId}/logs")
    public Result<List<TaskLogResponse>> getLogs(@PathVariable @Positive(message = INVALID_ID) long projectId) {
        return Result.success(projectService.getLogs(projectId));
    }

    @GetMapping("/{projectId}/metrics")
    public Result<List<StepMetrics>> getMetrics(@PathVariable @Positive(message = INVALID_ID) long projectId) {
        return Result.success(projectService.getMetrics(projectId));
    }
}
