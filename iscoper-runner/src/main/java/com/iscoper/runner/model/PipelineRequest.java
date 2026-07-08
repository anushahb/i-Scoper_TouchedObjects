package com.iscoper.runner.model;

public record PipelineRequest(
    String backendGitUrl,
    String uiUrl,
    String seleniumTestsPath
) {}
