package com.christine.ingestion.scheduler;

import com.christine.ingestion.github.GitHubClient;
import com.christine.ingestion.github.GitHubEvent;
import com.christine.ingestion.metrics.MetricsPublisher;
import com.christine.ingestion.queue.SqsProducerService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The "ingestion" half of the pipeline: on a fixed schedule, poll GitHub and push
 * whatever comes back onto the queue. Kept separate from SqsConsumerService so the
 * two sides (producer, consumer) can be reasoned about, tested, and scaled
 * independently - the same separation the real Teamwork Graph ingestion pipeline
 * would need between "fetch from third-party source" and "process into the graph".
 */
@Component
public class PollingScheduler {

    private final GitHubClient gitHubClient;
    private final SqsProducerService producerService;
    private final MetricsPublisher metrics;

    public PollingScheduler(
            GitHubClient gitHubClient,
            SqsProducerService producerService,
            MetricsPublisher metrics
    ) {
        this.gitHubClient = gitHubClient;
        this.producerService = producerService;
        this.metrics = metrics;
    }

    // Every 2 minutes. GitHub's unauthenticated rate limit is 60 requests/hour, so this
    // stays comfortably within it even with zero token configured.
    @Scheduled(fixedDelay = 120_000)
    public void pollAndPublish() {
        List<GitHubEvent> events = gitHubClient.pollRecentEvents();
        metrics.recordEventsPolled(events.size());

        for (GitHubEvent event : events) {
            producerService.publish(event);
        }
    }
}
