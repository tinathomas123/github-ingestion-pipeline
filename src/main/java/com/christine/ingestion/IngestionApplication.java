package com.christine.ingestion;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Entry point.
 *
 * Pipeline shape: GitHub API --poll--> SQS queue --consume--> DynamoDB (idempotent)
 *                                                      |
 *                                                      v (on repeated failure)
 *                                                   DLQ --replay--> back onto main queue
 *
 * See docs/DESIGN.md for the full write-up and docs/RUNBOOK.md for on-call steps.
 */
@SpringBootApplication
@EnableScheduling
public class IngestionApplication {
    public static void main(String[] args) {
        SpringApplication.run(IngestionApplication.class, args);
    }
}
