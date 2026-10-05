package com.christine.ingestion.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class HealthController {

    @GetMapping("/")
    public Map<String, String> status() {
        return Map.of(
                "service", "github-ingestion-pipeline",
                "status", "running"
        );
    }
}
