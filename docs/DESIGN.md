# Design: GitHub Activity Ingestion Pipeline

## Context

Built as a portfolio project to get hands-on with the patterns behind third-party data
ingestion pipelines: message queues, idempotent processing, dead-letter handling, and
basic observability. Not a production system - scoped deliberately small so every
piece could be built, tested, and genuinely understood rather than copied.

## Architecture

```
GitHub REST API
      |
      | poll every 2 min (ETag-conditional)
      v
PollingScheduler --publish--> SQS main queue
                                     |
                                     | consume (long poll, every 5s)
                                     v
                            SqsConsumerService
                                     |
                      +--------------+--------------+
                      | success                     | failure (exception)
                      v                              v
         EventRepository.saveIfAbsent()      message not deleted
         (conditional write to DynamoDB)      -> redelivered after
                      |                          visibility timeout
                      v                              |
              CloudWatch metric                      | after 3 failures
         (EventsIngested / DuplicatesSkipped)         v
                                              SQS redrive policy
                                              -> moves message to DLQ
                                                       |
                                          CloudWatch alarm fires
                                          (DLQ depth > 0)
                                                       |
                                     on-call engineer inspects via
                                     GET /dlq/messages, fixes root
                                     cause, then POST /dlq/replay
```

## Key decisions and tradeoffs

### Why SQS standard queue, not FIFO or Kafka
SQS standard was chosen over FIFO because GitHub events for a single repo don't need
strict ordering for this use case (each event is independent), and standard queues are
simpler and cheaper. It was chosen over Kafka because AWS-native tooling matched
existing AWS certification and let the project focus on the ingestion patterns rather
than standing up and operating a Kafka cluster. In a role using Kafka specifically, the
same idempotency and DLQ patterns apply - the delivery mechanism changes, the
correctness problem (at-least-once delivery, duplicate handling) does not.

### Why idempotency is enforced in DynamoDB, not in SQS
SQS standard queues guarantee at-least-once delivery, not exactly-once - a message can
be redelivered after a consumer crash, a timeout, or a redrive. Rather than trying to
de-duplicate at the queue level, the conditional write in `EventRepository` makes the
*storage* operation idempotent: writing the same event twice is a safe no-op. This
pushes the correctness guarantee to the one place it actually needs to hold.

### Why polling, not webhooks
A webhook listener would be the production-correct choice (no polling delay, no rate
limit pressure) but requires a publicly reachable endpoint and secret management that
add complexity without teaching a new pattern. Polling-with-ETags was the pragmatic
choice for a personal project; this tradeoff - and when you'd actually switch to
webhooks - is worth being able to discuss.

### Why retry/DLQ logic lives in SQS configuration, not application code
The consumer either deletes a message (success) or doesn't (failure). SQS's own
redrive policy handles everything else: redelivery after the visibility timeout, and
routing to the DLQ after `maxReceiveCount` failures. This keeps the retry behaviour
tunable (change a number in the queue config) without a code change or redeploy.

## What a production version would add

- Webhooks instead of polling, for low-latency ingestion.
- A FIFO queue or partition-aware consumer if event ordering mattered.
- Structured logging with trace IDs to follow one event across all three services.
- Testcontainers-based integration tests against DynamoDB Local and ElasticMQ, not
  just unit tests.
- Permission-awareness: if this fed a searchable index, every write would need to
  carry the ACL/visibility of the source repo, and every read would need to filter by
  the requesting user's access - not implemented here, since it has no meaning for a
  single-user personal project, but it's the single biggest gap between this and a
  real ingestion-for-search pipeline.
