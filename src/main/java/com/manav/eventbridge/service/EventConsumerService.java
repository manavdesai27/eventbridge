package com.manav.eventbridge.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class EventConsumerService {

    private static final Logger log = LoggerFactory.getLogger(EventConsumerService.class);

    private final EventProcessingService processingService;

    public EventConsumerService(EventProcessingService processingService) {
        this.processingService = processingService;
    }

    @KafkaListener(topics = "event-topic", groupId = "eventbridge-group")
    public void onMessage(Map<String, Object> message) {
        log.debug("Consumed message: {}", message);
        processingService.process(message);
    }
}
