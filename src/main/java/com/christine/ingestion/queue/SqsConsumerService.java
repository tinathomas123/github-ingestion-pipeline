package com.christine.ingestion.queue;

import com.christine.ingestion.metrics.MetricsPublisher;
import com.christine.ingestion.storage.EventRepository;
import com.christine.ingestion.storage.IngestedEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;

import java.util.List;

/**
 * Consumes messages from the main queue, writes them idempotently to DynamoDB, and
 * deletes the message from the queue only on success.
 *
 * Retry/DLQ design (this is the part worth explaining in an interview, since none of
 * it is visible in this file): the SQS queue itself is configured with a redrive
 * policy (see scripts/setup-aws-resources.sh) that says "after 3 failed receives,
 * move this message to the DLQ automatically." This consumer doesn't implement retry
 * logic itself - it just does the simplest possible thing (succeed -> delete,
 * fail -> don't delete) and lets SQS's own redrive mechanism handle the rest. That's
 * a deliberate choice: fewer moving parts in application code, and the retry/DLQ
 * behaviour is configuration, not code, so it can be tuned without a redeploy.
 */
@Service
public class SqsConsumerService {

    private static final Logger log = LoggerFactory.getLogger(SqsConsumerService.class);

    private final SqsClient sqsClient;
    private final EventRepository eventRepository;
    private final MetricsPublisher metrics;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String queueUrl;

    public SqsConsumerService(
            SqsClient sqsClient,
            EventRepository eventRepository,
            MetricsPublisher metrics,
            @Value("${aws.sqs.queue-url}") String queueUrl
    ) {
        this.sqsClient = sqsClient;
        this.eventRepository = eventRepository;
        this.metrics = metrics;
        this.queueUrl = queueUrl;
    }

    // Long polling (waitTimeSeconds=20) rather than tight looping: this cuts the
    // number of empty ReceiveMessage calls dramatically, which matters once you're
    // paying per-request even at small scale, and it's standard SQS practice.
    @Scheduled(fixedDelay = 5000)
    public void pollAndProcess() {
        ReceiveMessageRequest request = ReceiveMessageRequest.builder()
                .queueUrl(queueUrl)
                .maxNumberOfMessages(10)
                .waitTimeSeconds(20)
                .build();

        List<Message> messages = sqsClient.receiveMessage(request).messages();

        for (Message message : messages) {
            processMessage(message);
        }
    }

    private void processMessage(Message message) {
        try {
            JsonNode node = objectMapper.readTree(message.body());

            IngestedEvent event = new IngestedEvent();
            event.setEventId(node.path("id").asText());
            event.setEventType(node.path("type").asText());
            event.setRepoName(node.path("repo").path("name").asText());
            event.setActorLogin(node.path("actor").path("login").asText());
            event.setCreatedAt(node.path("created_at").asText());
            event.setRawJson(message.body());

            boolean wasNew = eventRepository.saveIfAbsent(event);
            if (wasNew) {
                metrics.recordEventIngested();
            } else {
                metrics.recordDuplicateSkipped();
            }

            // Only delete on confirmed success. If this line never runs because an
            // exception was thrown above, the message becomes visible again after the
            // visibility timeout and gets retried - eventually landing in the DLQ if it
            // keeps failing. This is the entire retry mechanism.
            sqsClient.deleteMessage(DeleteMessageRequest.builder()
                    .queueUrl(queueUrl)
                    .receiptHandle(message.receiptHandle())
                    .build());

        } catch (Exception e) {
            log.error("Failed to process message {} - leaving in queue for retry", message.messageId(), e);
            metrics.recordEventFailed();
            // Deliberately not deleting the message here - see class-level comment.
        }
    }
}
