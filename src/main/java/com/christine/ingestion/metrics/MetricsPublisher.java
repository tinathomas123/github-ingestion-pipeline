package com.christine.ingestion.metrics;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.model.*;

import java.time.Instant;

/**
 * Publishes a small set of custom metrics so the pipeline's health is visible without
 * reading logs. Kept deliberately minimal - three metrics, not thirty - because a
 * portfolio project should demonstrate the *pattern* of observability, not simulate
 * a full production dashboard.
 *
 * In the AWS console: CloudWatch > Metrics > "GitHubIngestionPipeline" namespace.
 * The alarm built on top of EventsFailed (see scripts/setup-aws-resources.sh) is what
 * turns this from "numbers nobody looks at" into something that pages you.
 */
@Component
public class MetricsPublisher {

    private static final Logger log = LoggerFactory.getLogger(MetricsPublisher.class);
    private static final String NAMESPACE = "GitHubIngestionPipeline";

    private final CloudWatchClient cloudWatchClient;

    public MetricsPublisher(CloudWatchClient cloudWatchClient) {
        this.cloudWatchClient = cloudWatchClient;
    }

    public void recordEventsPolled(int count) {
        publish("EventsPolled", count);
    }

    public void recordEventIngested() {
        publish("EventsIngested", 1);
    }

    public void recordEventFailed() {
        publish("EventsFailed", 1);
    }

    public void recordDuplicateSkipped() {
        publish("DuplicatesSkipped", 1);
    }

    private void publish(String metricName, double value) {
        try {
            MetricDatum datum = MetricDatum.builder()
                    .metricName(metricName)
                    .unit(StandardUnit.COUNT)
                    .value(value)
                    .timestamp(Instant.now())
                    .build();

            cloudWatchClient.putMetricData(PutMetricDataRequest.builder()
                    .namespace(NAMESPACE)
                    .metricData(datum)
                    .build());
        } catch (Exception e) {
            // Metrics publishing must never break the actual pipeline - log and move on.
            log.warn("Failed to publish metric {}: {}", metricName, e.getMessage());
        }
    }
}
