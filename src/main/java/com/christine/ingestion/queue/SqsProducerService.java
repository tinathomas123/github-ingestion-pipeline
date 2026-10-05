package com.christine.ingestion.queue;

import com.christine.ingestion.github.GitHubEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

import java.util.Map;

/**
 * Pushes each fetched GitHub event onto the main SQS queue as its own message.
 *
 * Deliberately one message per event, not a batch payload - this is what lets the
 * consumer process, retry, and DLQ-route each event independently. If one event in a
 * batch of fifty fails, you don't want to reprocess the other forty-nine.
 */
@Service
public class SqsProducerService {

    private static final Logger log = LoggerFactory.getLogger(SqsProducerService.class);

    private final SqsClient sqsClient;
    private final String queueUrl;

    public SqsProducerService(SqsClient sqsClient, @Value("${aws.sqs.queue-url}") String queueUrl) {
        this.sqsClient = sqsClient;
        this.queueUrl = queueUrl;
    }

    public void publish(GitHubEvent event) {
        SendMessageRequest request = SendMessageRequest.builder()
                .queueUrl(queueUrl)
                .messageBody(event.rawJson())
                // messageDeduplicationId only applies to FIFO queues; for a standard
                // queue (used here, see scripts/setup-aws-resources.sh for why) this is
                // a no-op, and idempotency is instead handled at write-time in DynamoDB -
                // see storage/EventRepository.java for where that actually happens.
                .messageAttributes(Map.of(
                        "eventId", MessageAttributeValue.builder()
                                .dataType("String")
                                .stringValue(event.eventId())
                                .build(),
                        "eventType", MessageAttributeValue.builder()
                                .dataType("String")
                                .stringValue(event.type())
                                .build()
                ))
                .build();

        sqsClient.sendMessage(request);
        log.info("Published event {} ({}) to queue", event.eventId(), event.type());
    }
}
