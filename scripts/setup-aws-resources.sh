#!/usr/bin/env bash
# Provisions everything this project needs: a DLQ, a main SQS queue wired to that DLQ
# via a redrive policy, and a DynamoDB table. Run once before starting the app.
#
# Requires: AWS CLI v2, configured with credentials (aws configure) and a region.
# Costs: everything here is covered by DynamoDB's and SQS's permanent free tier at the
# scale this project runs at - see the usage-alert step below before you start.

set -euo pipefail

REGION="ap-southeast-2"
MAIN_QUEUE_NAME="github-ingestion-queue"
DLQ_NAME="github-ingestion-dlq"
TABLE_NAME="github-ingested-events"
MAX_RECEIVE_COUNT=3   # after 3 failed processing attempts, a message moves to the DLQ

echo "Step 0: turn on free tier usage alerts (one-time, does nothing if already set)"
echo "  -> Billing console > Billing preferences > Free Tier alerts. Do this manually once."
echo ""

echo "Step 1: creating the dead-letter queue ($DLQ_NAME)..."
DLQ_URL=$(aws sqs create-queue \
  --queue-name "$DLQ_NAME" \
  --region "$REGION" \
  --query 'QueueUrl' --output text)

DLQ_ARN=$(aws sqs get-queue-attributes \
  --queue-url "$DLQ_URL" \
  --attribute-names QueueArn \
  --region "$REGION" \
  --query 'Attributes.QueueArn' --output text)

echo "  DLQ URL: $DLQ_URL"
echo "  DLQ ARN: $DLQ_ARN"
echo ""

echo "Step 2: creating the main queue ($MAIN_QUEUE_NAME), wired to the DLQ..."
REDRIVE_POLICY=$(cat <<EOF
{"deadLetterTargetArn":"$DLQ_ARN","maxReceiveCount":$MAX_RECEIVE_COUNT}
EOF
)

MAIN_QUEUE_URL=$(aws sqs create-queue \
  --queue-name "$MAIN_QUEUE_NAME" \
  --region "$REGION" \
  --attributes "{\"RedrivePolicy\":\"$(echo "$REDRIVE_POLICY" | sed 's/"/\\"/g')\",\"VisibilityTimeout\":\"60\"}" \
  --query 'QueueUrl' --output text)

echo "  Main queue URL: $MAIN_QUEUE_URL"
echo ""

echo "Step 3: creating the DynamoDB table ($TABLE_NAME)..."
aws dynamodb create-table \
  --table-name "$TABLE_NAME" \
  --attribute-definitions AttributeName=eventId,AttributeType=S \
  --key-schema AttributeName=eventId,KeyType=HASH \
  --billing-mode PAY_PER_REQUEST \
  --region "$REGION" > /dev/null

echo "  Table created (on-demand billing - no capacity to tune, and still inside the"
echo "  always-free tier at this project's scale)."
echo ""

echo "Step 4: creating a CloudWatch alarm on the DLQ depth..."
aws cloudwatch put-metric-alarm \
  --alarm-name "github-ingestion-dlq-not-empty" \
  --namespace "AWS/SQS" \
  --metric-name "ApproximateNumberOfMessagesVisible" \
  --dimensions Name=QueueName,Value="$DLQ_NAME" \
  --statistic Maximum \
  --period 300 \
  --evaluation-periods 1 \
  --threshold 0 \
  --comparison-operator GreaterThanThreshold \
  --region "$REGION"

echo ""
echo "Done. Export these before running the app:"
echo ""
echo "  export SQS_QUEUE_URL=\"$MAIN_QUEUE_URL\""
echo "  export SQS_DLQ_URL=\"$DLQ_URL\""
echo "  export DYNAMODB_TABLE_NAME=\"$TABLE_NAME\""
echo ""
echo "To also get an email when the DLQ alarm fires, create an SNS topic, subscribe your"
echo "email, and add '--alarm-actions <topic-arn>' to the put-metric-alarm command above."
