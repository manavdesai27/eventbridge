package com.manav.eventbridge.e2e;

import com.manav.eventbridge.EventBridgeApplication;
import com.manav.eventbridge.dto.EventIngestRequest;
import com.manav.eventbridge.model.ProcessedMessage;
import com.manav.eventbridge.model.ProcessedStatus;
import com.manav.eventbridge.repository.ProcessedMessageRepository;
import com.manav.eventbridge.service.OutboxPublisherService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import com.fasterxml.jackson.databind.ObjectMapper;


import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static java.time.Duration.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = EventBridgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test-external")
class EventBridgeE2EIT {



    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        // enable scheduling for this test via property override
        registry.add("spring.task.scheduling.enabled", () -> true);
        registry.add("outbox.publisher.fixed-delay", () -> 200);
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    OutboxPublisherService publisherService;

    @Autowired
    ProcessedMessageRepository processedRepo;

    @Test
    @Timeout(30)
    void endToEnd_happyPath() throws Exception {
        String idem = UUID.randomUUID().toString();
        EventIngestRequest req = new EventIngestRequest();
        req.setEventType("user.created");
        req.setPayload("{\"id\":123}");
        req.setIdempotencyKey(idem);

        ObjectMapper mapper = new ObjectMapper();
        String body = mapper.writeValueAsString(req);

        mockMvc.perform(post("/api/v1/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Client-Id", "e2e-client")
                        .content(body))
                .andExpect(status().isAccepted());

        // Await until consumer processes (scheduler publishing + kafka consumer)
        await().atMost(ofSeconds(20)).pollInterval(ofMillis(200)).untilAsserted(() -> {
            Optional<ProcessedMessage> found = processedRepo.findByIdempotencyKey(idem);
            assertThat(found).isPresent();
            assertThat(found.get().getStatus()).isEqualTo(ProcessedStatus.COMPLETED);
        });
    }
}
