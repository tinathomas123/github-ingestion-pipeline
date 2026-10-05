# Runbook: GitHub Ingestion Pipeline

## Alarm: "github-ingestion-dlq-not-empty"

**What it means:** at least one message has failed processing 3 times and has been
moved to the dead-letter queue. The pipeline is still running - this message is just
stuck - but it means something about this specific event broke the consumer.

**First steps:**

1. Inspect what's in the DLQ before doing anything else:
   ```
   curl http://localhost:8080/dlq/messages
   ```
2. Read the message body. Common causes to check, in order of likelihood:
   - **Malformed payload** - GitHub occasionally sends an event shape the parser
     doesn't expect (a field missing or null). Check the application logs around the
     time this message first failed for a stack trace from `SqsConsumerService`.
   - **DynamoDB throttling or outage** - check the DynamoDB table metrics; at
     PAY_PER_REQUEST billing this is rare but not impossible under a burst.
   - **A bug in event parsing or storage logic** - if every recent message is failing
     the same way, this is more likely than a one-off bad payload.
3. **Do not replay yet if the root cause is a code bug.** Replaying will just send the
   message back through the same broken code path and it will fail 3 more times and
   land back in the DLQ. Fix and redeploy first.
4. Once you're confident the underlying issue is fixed (or the message itself was a
   one-off bad payload that a retry would now handle):
   ```
   curl -X POST http://localhost:8080/dlq/replay?max=10
   ```
5. Confirm the alarm clears (DLQ depth returns to 0) within a few minutes.

## Alarm: no "EventsPolled" metric for over 10 minutes (not yet wired to an alarm -
## suggested next addition)

**What it would mean:** the scheduler has stopped running or GitHub is unreachable.

**First steps:**
1. Check the application is still running (`GET /`).
2. Check application logs for repeated errors from `GitHubClient` - a GitHub outage or
   rate-limit exhaustion (HTTP 403) would show here.
3. If rate-limited: confirm `GITHUB_TOKEN` is set - the unauthenticated limit (60/hr)
   is easy to exhaust if the poll interval is ever reduced from the default 2 minutes.

## General notes

- This is a personal/portfolio deployment, not a monitored production service - there
  is no on-call rotation or paging behind these alarms. They're built and documented
  the way a real on-call alarm and runbook would be, as practice for exactly that.
- Queue, table and alarm names are all in `scripts/setup-aws-resources.sh` if anything
  here needs to be looked up directly in the AWS console.
