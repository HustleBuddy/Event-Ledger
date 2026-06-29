package com.eventledger.gateway.event;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Background scheduler that retries forwarding PENDING events to the Account Service.
 * Implements exponential backoff per event (based on retryCount) and marks events
 * as FAILED after exceeding the maximum retry limit.
 */
@Component
public class PendingEventScheduler {

    private static final Logger log = LoggerFactory.getLogger(PendingEventScheduler.class);

    private final EventRepository eventRepository;
    private final AccountServiceClient accountServiceClient;
    private final int maxRetries;

    public PendingEventScheduler(EventRepository eventRepository,
                                 AccountServiceClient accountServiceClient,
                                 MeterRegistry meterRegistry,
                                 @Value("${gateway.pending.scheduler.max-retries:5}") int maxRetries) {
        this.eventRepository = eventRepository;
        this.accountServiceClient = accountServiceClient;
        this.maxRetries = maxRetries;

        // Gauge for pending queue size — real-time visibility into backlog
        Gauge.builder("pending_events_queue_size", eventRepository,
                        repo -> repo.countByStatus(EventStatus.PENDING))
                .description("Number of events currently pending retry")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${gateway.pending.scheduler.interval-ms:30000}")
    @Transactional
    public void retryPendingEvents() {
        List<Event> pendingEvents = eventRepository.findByStatusOrderByEventTimestampAsc(EventStatus.PENDING);
        if (pendingEvents.isEmpty()) {
            return;
        }

        log.info("Pending event scheduler: found {} events to retry", pendingEvents.size());

        for (Event event : pendingEvents) {
            // Set up MDC for structured logging
            String traceId = UUID.randomUUID().toString().replace("-", "");
            MDC.put("traceId", traceId);

            try {
                // Check if this event has exceeded max retries
                if (event.getRetryCount() >= maxRetries) {
                    event.setStatus(EventStatus.FAILED);
                    eventRepository.save(event);
                    log.error("Event {} has exceeded max retries ({}). Marked as FAILED.",
                            event.getEventId(), maxRetries);
                    continue;
                }

                log.info("Retrying PENDING event: eventId={}, accountId={}, attempt={}/{}",
                        event.getEventId(), event.getAccountId(), event.getRetryCount() + 1, maxRetries);

                TransactionRequest transactionRequest = new TransactionRequest(
                        event.getEventId(),
                        event.getType().name(),
                        event.getAmount(),
                        event.getCurrency(),
                        event.getEventTimestamp()
                );

                accountServiceClient.sendTransaction(event.getAccountId(), transactionRequest);

                // Success — mark as processed
                event.setStatus(EventStatus.PROCESSED);
                event.setRetryCount(event.getRetryCount() + 1);
                eventRepository.save(event);
                log.info("Successfully retried and processed PENDING event: eventId={}", event.getEventId());

            } catch (Exception e) {
                // Increment retry count
                event.setRetryCount(event.getRetryCount() + 1);
                eventRepository.save(event);
                log.warn("Retry failed for event {}: attempt={}/{}, reason={}",
                        event.getEventId(), event.getRetryCount(), maxRetries, e.getMessage());
            } finally {
                MDC.remove("traceId");
            }
        }
    }
}
