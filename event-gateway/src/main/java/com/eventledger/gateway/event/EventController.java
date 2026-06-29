package com.eventledger.gateway.event;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
public class EventController {

    private final EventService eventService;

    public EventController(EventService eventService) {
        this.eventService = eventService;
    }

    @PostMapping("/events")
    public ResponseEntity<EventResponse> createEvent(@Valid @RequestBody EventRequest request) {
        EventProcessResult result = eventService.processEvent(request);
        EventResponse response = new EventResponse(result.getEvent());
        if (result.isDuplicate()) {
            // "On a duplicate submission, return the original event with an appropriate status code."
            // Return 200 OK for duplicate (201 Created is for new resources)
            return ResponseEntity.ok(response);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/events/{id}")
    public ResponseEntity<EventResponse> getEventById(@PathVariable("id") String id) {
        return eventService.getEventById(id)
                .map(event -> ResponseEntity.ok(new EventResponse(event)))
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/events")
    public ResponseEntity<List<EventResponse>> listEvents(@RequestParam(value = "account", required = false) String accountId) {
        if (accountId == null || accountId.isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        List<EventResponse> list = eventService.getEventsByAccountId(accountId)
                .stream()
                .map(EventResponse::new)
                .collect(Collectors.toList());
        return ResponseEntity.ok(list);
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> healthCheck() {
        Map<String, String> status = new HashMap<>();
        status.put("status", "UP");
        status.put("service", "event-gateway");
        return ResponseEntity.ok(status);
    }
}
