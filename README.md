# GitHub Activity Ingestion Pipeline

A small portfolio project: polls the GitHub API for a repo's activity, pushes events
onto an AWS SQS queue, consumes them idempotently into DynamoDB, retries and routes
failures to a dead-letter queue, and publishes basic CloudWatch metrics and an alarm.

Built to get genuine, hands-on practice with the patterns behind backend/platform
ingestion roles - message queues, idempotency, DLQ handling, and observability - using
tools I hadn't worked with professionally before this project (SQS, DynamoDB,
CloudWatch). See `docs/DESIGN.md` for the architecture and the tradeoffs behind it, and
`docs/RUNBOOK.md` for what an on-call engineer would do if the DLQ alarm fired.

## Architecture (see docs/DESIGN.md for the full diagram and reasoning)

GitHub API → poll → SQS queue → Spring Boot consumer → DynamoDB (idempotent write)
                                        |
                                 on repeated failure
                                        v
                                      DLQ → inspect/replay via REST endpoint

## Prerequisites

- Java 17
- Maven
- Docker (optional, for the containerised run)
- An AWS account with the CLI configured (`aws configure`)
- (Optional) A GitHub personal access token, to raise the API rate limit from 60 to
  5,000 requests/hour - not required for this project's poll frequency

## 1. Provision AWS resources

```bash
chmod +x scripts/setup-aws-resources.sh
./scripts/setup-aws-resources.sh
```

This creates the SQS main queue, the DLQ (wired via a redrive policy), the DynamoDB
table, and a CloudWatch alarm on DLQ depth. It prints the environment variables you
need for the next step.

**Before running this:** turn on Free Tier Usage Alerts in the AWS Billing console
(Billing Preferences). Everything this project uses is covered by AWS's permanent free
tier at this scale, but it costs nothing to have the safety net on.

## 2. Configure and run locally

```bash
export SQS_QUEUE_URL="<from step 1>"
export SQS_DLQ_URL="<from step 1>"
export DYNAMODB_TABLE_NAME="github-ingested-events"
export GITHUB_TOKEN="<optional>"

mvn spring-boot:run
```

Edit `src/main/resources/application.yml` to point `github.repo-owner` /
`github.repo-name` at any public repository you like.

## 3. Run with Docker instead

```bash
docker build -t github-ingestion-pipeline .
docker run -p 8080:8080 \
  -e SQS_QUEUE_URL="<from step 1>" \
  -e SQS_DLQ_URL="<from step 1>" \
  -e DYNAMODB_TABLE_NAME="github-ingested-events" \
  -e AWS_ACCESS_KEY_ID="<your key>" \
  -e AWS_SECRET_ACCESS_KEY="<your secret>" \
  github-ingestion-pipeline
```

## Verifying it works

- `GET http://localhost:8080/` - health check
- Watch the logs: you should see "Polled N event(s)", "Published event...", and
  "Duplicate event... skipping" if the same event is ever redelivered
- Check the DynamoDB table in the AWS console to see ingested events land
- `GET http://localhost:8080/dlq/messages` - see anything currently in the DLQ
- `POST http://localhost:8080/dlq/replay?max=10` - replay DLQ messages

## Proving the idempotency and DLQ behaviour actually works

These are worth doing once and keeping notes on, since "I built it" is a much weaker
interview answer than "I broke it on purpose and watched it recover correctly":

1. **Idempotency:** manually re-send a message with an eventId already in the table
   (e.g. via the AWS SQS console's "Send message" button, pasting a raw event JSON
   you've already seen ingested). Confirm the log shows "Duplicate event... skipping"
   and the DynamoDB item count doesn't increase.
2. **DLQ:** temporarily break something (e.g. have `EventRepository` throw on purpose,
   or point `DYNAMODB_TABLE_NAME` at a table that doesn't exist) and confirm: the
   message fails 3 times, lands in the DLQ, the CloudWatch alarm fires, and
   `GET /dlq/messages` shows it. Then fix the break and confirm `POST /dlq/replay`
   successfully reprocesses it.

## What this project deliberately doesn't cover

See the "What a production version would add" section in `docs/DESIGN.md` - webhooks
instead of polling, FIFO/ordering guarantees, structured tracing, integration tests
against real local AWS services, and permission-awareness, which has no meaning for a
single-user personal project but would be a first-class concern in a real
ingestion-for-search pipeline.
