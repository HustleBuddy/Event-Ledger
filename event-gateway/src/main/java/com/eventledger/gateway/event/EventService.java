package com.eventledger.gateway.event;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Optional;

@Service
public class EventService {

    private static final Logger log = LoggerFactory.getLogger(EventService.class);

    private final EventRepository eventRepository;
    private final AccountServiceClient accountServiceClient;
    private final Counter duplicateEventsCounter;
    private final Counter processedEventsCounter;
    private final Counter failedEventsCounter;
    private final io.micrometer.core.instrument.Timer eventProcessingTimer;

    public EventService(EventRepository eventRepository, AccountServiceClient accountServiceClient, MeterRegistry meterRegistry) {
        this.eventRepository = eventRepository;
        this.accountServiceClient = accountServiceClient;
        this.duplicateEventsCounter = Counter.builder("duplicate_events_total")
                .description("Total number of duplicate event submissions received")
                .register(meterRegistry);
        this.processedEventsCounter = Counter.builder("processed_events_total")
                .description("Total number of successfully processed events")
                .register(meterRegistry);
        this.failedEventsCounter = Counter.builder("failed_events_total")
                .description("Total number of failed event processing attempts")
                .register(meterRegistry);
        this.eventProcessingTimer = io.micrometer.core.instrument.Timer.builder("event_processing_duration_seconds")
                .description("Duration of new event processing in seconds")
                .register(meterRegistry);
    }

    @Transactional
    public EventProcessResult processEvent(EventRequest request) {
        Optional<Event> existingEvent = eventRepository.findById(request.getEventId());
        if (existingEvent.isPresent()) {
            log.info("Duplicate event detected: eventId={}", request.getEventId());
            duplicateEventsCounter.increment();
            return new EventProcessResult(existingEvent.get(), true);
        }

        return eventProcessingTimer.record(() -> {
            log.info("Processing new event: eventId={}, accountId={}, type={}, amount={}",
                    request.getEventId(), request.getAccountId(), request.getType(), request.getAmount());

            Event event = new Event(
                    request.getEventId(),
                    request.getAccountId(),
                    EventType.valueOf(request.getType()),
                    request.getAmount(),
                    request.getCurrency(),
                    request.getEventTimestamp(),
                    request.getMetadata()
            );

            // Store event locally first (never lose an event)
            Event savedEvent = eventRepository.save(event);

            // Forward transaction to Account Service
            TransactionRequest transactionRequest = new TransactionRequest(
                    savedEvent.getEventId(),
                    savedEvent.getType().name(),
                    savedEvent.getAmount(),
                    savedEvent.getCurrency(),
                    savedEvent.getEventTimestamp()
            );

            try {
                accountServiceClient.sendTransaction(savedEvent.getAccountId(), transactionRequest);
                savedEvent.setStatus(EventStatus.PROCESSED);
                processedEventsCounter.increment();
                log.info("Event {} successfully forwarded to Account Service", savedEvent.getEventId());
            } catch (Exception e) {
                savedEvent.setStatus(EventStatus.PENDING);
                failedEventsCounter.increment();
                log.warn("Account Service unavailable for event {}. Marked as PENDING for async retry. Reason: {}",
                        savedEvent.getEventId(), e.getMessage());
            }
            eventRepository.save(savedEvent);

            return new EventProcessResult(savedEvent, false);
        });
    }

    public Optional<Event> getEventById(String eventId) {
        return eventRepository.findById(eventId);
    }

    public List<Event> getEventsByAccountId(String accountId) {
        return eventRepository.findByAccountIdOrderByEventTimestampAsc(accountId);
    }
}
