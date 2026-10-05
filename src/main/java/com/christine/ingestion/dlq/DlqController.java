package com.christine.ingestion.dlq;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.*;

import java.util.List;
import java.util.Map;

/**
 * This is the "DLQ cleanup and replay" requirement from the ad, made concrete.
 *
 * Two operations, kept deliberately simple:
 *   GET  /dlq/messages  - see what's stuck in the DLQ and why, without guessing
 *   POST /dlq/replay    - move messages back onto the main queue for reprocessing
 *
 * This would be a runbook action an on-call engineer takes, not something that runs
 * automatically - replaying blindly can create an infinite failure loop if the
 * underlying problem (a bad message, a bug) hasn't been fixed yet. See
 * docs/RUNBOOK.md for the judgement call that goes with this endpoint.
 */
@RestController
@RequestMapping("/dlq")
public class DlqController {

    private static final Logger log = LoggerFactory.getLogger(DlqController.class);

    private final SqsClient sqsClient;
    private final String mainQueueUrl;
    private final String dlqUrl;

    public DlqController(
            SqsClient sqsClient,
            @Value("${aws.sqs.queue-url}") String mainQueueUrl,
            @Value("${aws.sqs.dlq-url}") String dlqUrl
    ) {
        this.sqsClient = sqsClient;
        this.mainQueueUrl = mainQueueUrl;
        this.dlqUrl = dlqUrl;
    }

    @GetMapping("/messages")
    public List<Map<String, String>> listDlqMessages() {
        ReceiveMessageRequest request = ReceiveMessageRequest.builder()
                .queueUrl(dlqUrl)
                .maxNumberOfMessages(10)
                .visibilityTimeout(5) // short - we're just looking, not claiming them
                .build();

        return sqsClient.receiveMessage(request).messages().stream()
                .map(m -> Map.of(
                        "messageId", m.messageId(),
                        "body", m.body()
                ))
                .toList();
    }

    @PostMapping("/replay")
    public Map<String, Object> replayDlqMessages(@RequestParam(defaultValue = "10") int max) {
        ReceiveMessageRequest request = ReceiveMessageRequest.builder()
                .queueUrl(dlqUrl)
                .maxNumberOfMessages(Math.min(max, 10))
                .build();

        List<Message> messages = sqsClient.receiveMessage(request).messages();
        int replayed = 0;

        for (Message message : messages) {
            // Put it back on the main queue...
            sqsClient.sendMessage(SendMessageRequest.builder()
                    .queueUrl(mainQueueUrl)
                    .messageBody(message.body())
                    .build());

            // ...then remove it from the DLQ so it isn't replayed twice.
            sqsClient.deleteMessage(DeleteMessageRequest.builder()
                    .queueUrl(dlqUrl)
                    .receiptHandle(message.receiptHandle())
                    .build());

            replayed++;
            log.info("Replayed DLQ message {} back to main queue", message.messageId());
        }

        return Map.of("replayedCount", replayed);
    }
}
