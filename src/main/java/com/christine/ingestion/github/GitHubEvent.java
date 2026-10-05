package com.christine.ingestion.github;

/**
 * A trimmed-down view of one GitHub event, just the fields the pipeline cares about.
 * The raw JSON is kept too, so the consumer can store the full payload if needed later
 * without having to re-fetch it.
 */
public record GitHubEvent(
        String eventId,      // GitHub's own event id - this is what makes ingestion idempotent
        String type,         // e.g. "PushEvent", "IssuesEvent", "PullRequestEvent"
        String repoName,
        String actorLogin,
        String createdAt,    // ISO-8601 string, as returned by GitHub
        String rawJson        // the full event payload, stored as-is
) {
}
