package com.christine.ingestion.storage;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * This is intentionally a small, dependency-free test, not a full DynamoDB Local
 * integration test. For a real production service, the next step here would be
 * Testcontainers running DynamoDB Local, with a test that: writes an event, writes the
 * same event again, and asserts saveIfAbsent() returns false the second time. That's
 * the honest thing to say if asked "where would you take testing next" - this test
 * proves the item maps its fields correctly; it doesn't yet prove the conditional
 * write behaves correctly against a real table.
 */
class IngestedEventTest {

    @Test
    void settersAndGettersRoundTrip() {
        IngestedEvent event = new IngestedEvent();
        event.setEventId("12345");
        event.setEventType("PushEvent");
        event.setRepoName("octocat/Hello-World");
        event.setActorLogin("octocat");
        event.setCreatedAt("2026-09-30T00:00:00Z");
        event.setRawJson("{\"id\":\"12345\"}");

        assertEquals("12345", event.getEventId());
        assertEquals("PushEvent", event.getEventType());
        assertEquals("octocat/Hello-World", event.getRepoName());
        assertEquals("octocat", event.getActorLogin());
    }
}
