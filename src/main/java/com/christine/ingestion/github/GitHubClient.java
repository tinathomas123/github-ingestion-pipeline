package com.christine.ingestion.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;

/**
 * Polls GitHub's public "repo events" endpoint for one repository.
 *
 * This is a deliberately simple polling design rather than a webhook listener - no
 * public endpoint to expose, no webhook secret to manage, good enough to demonstrate
 * the ingestion pattern. A production version of this at Atlassian's scale would use
 * webhooks or GitHub's Events API with conditional requests (ETags) instead of polling
 * from scratch every time; that tradeoff is worth naming in an interview.
 */
@Component
public class GitHubClient {

    private static final Logger log = LoggerFactory.getLogger(GitHubClient.class);

    private final RestClient restClient;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String repoOwner;
    private final String repoName;

    // GitHub returns an ETag per response; sending it back on the next poll lets GitHub
    // reply "304 Not Modified" with no body when nothing changed, which doesn't count
    // against the rate limit. This is the one piece of real-world API hygiene worth
    // having even in a toy project.
    private volatile String lastEtag;

    public GitHubClient(
            @Value("${github.repo-owner}") String repoOwner,
            @Value("${github.repo-name}") String repoName,
            @Value("${github.token:}") String githubToken
    ) {
        this.repoOwner = repoOwner;
        this.repoName = repoName;

        RestClient.Builder builder = RestClient.builder()
                .baseUrl("https://api.github.com");

        // Works without a token (60 requests/hour, fine for a personal project polling
        // every few minutes), but a token raises that to 5,000/hour and is recommended.
        if (githubToken != null && !githubToken.isBlank()) {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + githubToken);
        }
        this.restClient = builder.build();
    }

    public List<GitHubEvent> pollRecentEvents() {
        List<GitHubEvent> events = new ArrayList<>();

        ResponseEntity<String> response;
        try {
            response = restClient.get()
                    .uri("/repos/{owner}/{repo}/events", repoOwner, repoName)
                    .headers(headers -> {
                        if (lastEtag != null) {
                            headers.set(HttpHeaders.IF_NONE_MATCH, lastEtag);
                        }
                    })
                    .retrieve()
                    .toEntity(String.class);
        } catch (Exception e) {
            // Deliberately swallow and log rather than throw: a failed poll should not
            // crash the scheduler. The next scheduled poll will simply try again.
            log.error("GitHub poll failed", e);
            return events;
        }

        if (response.getStatusCode() == HttpStatus.NOT_MODIFIED) {
            log.debug("No new GitHub events since last poll (304)");
            return events;
        }

        lastEtag = response.getHeaders().getETag();

        try {
            JsonNode root = objectMapper.readTree(response.getBody());
            for (JsonNode node : root) {
                events.add(new GitHubEvent(
                        node.path("id").asText(),
                        node.path("type").asText(),
                        node.path("repo").path("name").asText(),
                        node.path("actor").path("login").asText(),
                        node.path("created_at").asText(),
                        node.toString()
                ));
            }
        } catch (Exception e) {
            log.error("Failed to parse GitHub response", e);
        }

        log.info("Polled {} event(s) from {}/{}", events.size(), repoOwner, repoName);
        return events;
    }
}
