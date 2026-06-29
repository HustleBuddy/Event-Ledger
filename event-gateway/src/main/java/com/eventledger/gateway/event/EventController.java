package com.eventledger.gateway.event;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@Tag(name = "Events", description = "Endpoints for submitting and querying financial transaction events")
public class EventController {

    private final EventService eventService;

    public EventController(EventService eventService) {
        this.eventService = eventService;
    }

    @PostMapping("/events")
    @Operation(summary = "Submit a new transaction event", description = "Validates the payload, logs it locally, and applies it to the account service.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Event processed successfully"),
            @ApiResponse(responseCode = "200", description = "Duplicate event request detected (returns the original event payload)"),
            @ApiResponse(responseCode = "400", description = "Invalid payload or validation errors"),
            @ApiResponse(responseCode = "503", description = "Account Service is unavailable")
    })
    public ResponseEntity<EventResponse> createEvent(@Valid @RequestBody EventRequest request) {
        EventProcessResult result = eventService.processEvent(request);
        EventResponse response = new EventResponse(result.getEvent());
        if (result.isDuplicate()) {
            return ResponseEntity.ok(response);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/events/{id}")
    @Operation(summary = "Retrieve an event by ID", description = "Retrieves the event details stored locally on the gateway.")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Event not found"),
            @ApiResponse(responseCode = "200", description = "Event details found")
    })
    public ResponseEntity<EventResponse> getEventById(@PathVariable("id") String id) {
        return eventService.getEventById(id)
                .map(event -> ResponseEntity.ok(new EventResponse(event)))
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/events")
    @Operation(summary = "List events for an account", description = "Retrieves all events for a given account sorted chronologically.")
    @ApiResponses({
            @ApiResponse(responseCode = "400", description = "Account parameter is missing or invalid"),
            @ApiResponse(responseCode = "200", description = "List of events returned successfully")
    })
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
    @Operation(summary = "Health check", description = "Returns the status and service information.")
    public ResponseEntity<Map<String, String>> healthCheck() {
        Map<String, String> status = new HashMap<>();
        status.put("status", "UP");
        status.put("service", "event-gateway");
        return ResponseEntity.ok(status);
    }
}
