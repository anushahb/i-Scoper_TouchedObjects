package com.iscoper.runner.controller;

import com.iscoper.runner.model.PipelineRequest;
import com.iscoper.runner.service.PipelineService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@RestController
@RequestMapping("/api")
public class PipelineController {

    private final PipelineService pipelineService;

    public PipelineController(PipelineService pipelineService) {
        this.pipelineService = pipelineService;
    }

    @PostMapping("/run")
    public ResponseEntity<String> run(@RequestBody PipelineRequest req) {
        if (pipelineService.isRunning()) {
            return ResponseEntity.badRequest().body("Pipeline already running");
        }
        pipelineService.runPipeline(
            req.backendGitUrl(), req.uiUrl(), req.seleniumTestsPath()
        );
        return ResponseEntity.ok("Pipeline started");
    }

    @PostMapping("/stop")
    public ResponseEntity<String> stop() {
        pipelineService.stopAll();
        return ResponseEntity.ok("Stopped");
    }

    @GetMapping("/status")
    public ResponseEntity<String> status() {
        return ResponseEntity.ok(pipelineService.isRunning() ? "running" : "idle");
    }

    @PostMapping("/replay")
    public ResponseEntity<String> replay() {
        pipelineService.replayApis();
        return ResponseEntity.ok("Replay started");
    }

    /** Test status list — polled by the UI every 2s */
    @GetMapping("/tests")
    public ResponseEntity<?> tests() {
        return ResponseEntity.ok(pipelineService.getTestEvents());
    }

    /** Receives test pass/fail events pushed from conftest.py */
    @PostMapping("/test-event")
    public ResponseEntity<String> testEvent(@RequestBody Map<String, Object> event) {
        pipelineService.recordTestEvent(event);
        return ResponseEntity.ok("ok");
    }

    /** SSE endpoint — streams live log lines to the browser. */
    @GetMapping(value = "/logs", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter logs() {
        SseEmitter emitter = new SseEmitter(0L);
        ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor();
        exec.submit(() -> {
            try {
                while (true) {
                    String line = pipelineService.getLogQueue().take();
                    emitter.send(SseEmitter.event().data(line));
                }
            } catch (InterruptedException | IOException e) {
                emitter.complete();
            }
        });
        emitter.onCompletion(exec::shutdown);
        emitter.onTimeout(exec::shutdown);
        return emitter;
    }
}
