package com.christine.ingestion.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Expression;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.enhanced.dynamodb.model.PutItemEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;

import java.time.Instant;

/**
 * This class is where "idempotency" stops being a buzzword and becomes one specific
 * mechanism: a conditional write that only succeeds if the item doesn't already exist.
 *
 * Why this matters for the pipeline: SQS standard queues guarantee at-least-once
 * delivery, not exactly-once. A message can be delivered twice - after a consumer
 * crash and redelivery, for example. Without this check, the same GitHub event could
 * be written to DynamoDB twice (or trigger downstream side effects twice). With it,
 * the second write is rejected cheaply and the consumer just logs a duplicate and
 * moves on, instead of corrupting data.
 */
@Repository
public class EventRepository {

    private static final Logger log = LoggerFactory.getLogger(EventRepository.class);

    private final DynamoDbTable<IngestedEvent> table;

    public EventRepository(
            DynamoDbEnhancedClient enhancedClient,
            @Value("${aws.dynamodb.table-name}") String tableName
    ) {
        this.table = enhancedClient.table(tableName, TableSchema.fromBean(IngestedEvent.class));
    }

    /**
     * @return true if this was a new event (written), false if it was a duplicate
     *         (already existed, write skipped).
     */
    public boolean saveIfAbsent(IngestedEvent event) {
        event.setIngestedAt(Instant.now().toString());

        try {
            table.putItem(PutItemEnhancedRequest.builder(IngestedEvent.class)
                    .item(event)
                    // the actual idempotency check: reject the write if an item with
                    // this partition key is already there.
                    .conditionExpression(Expression.builder()
                            .expression("attribute_not_exists(eventId)")
                            .build())
                    .build());
            return true;
        } catch (ConditionalCheckFailedException e) {
            log.info("Duplicate event {} - already ingested, skipping", event.getEventId());
            return false;
        }
    }
}
