package com.yasirkhan.sa.controller;

import com.yasirkhan.sa.dto.LiveLatestResponse;
import com.yasirkhan.sa.dto.SessionResponse;
import com.yasirkhan.sa.dto.SessionStatusResponse;
import com.yasirkhan.sa.security.AuthenticatedUser;
import com.yasirkhan.sa.service.SessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sessions")
@Tag(name = "Sessions", description = "Sleep session lifecycle control and live status")
public class SessionController {

    private final SessionService sessionService;

    public SessionController(SessionService sessionService) {
        this.sessionService = sessionService;
    }

    @PostMapping("/start")
    @Operation(summary = "Start a new sleep session (requires both WRISTBAND and BEDSIDE_HUB online)")
    public ResponseEntity<SessionResponse> startSession(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.status(HttpStatus.CREATED).body(sessionService.startSession(currentUser.id()));
    }

    @GetMapping("/active")
    @Operation(summary = "Get the current user's active sleep session, or 204 if none")
    @ApiResponse(responseCode = "200", description = "Active sleep session returned")
    @ApiResponse(responseCode = "204", description = "No active sleep session")
    public ResponseEntity<SessionResponse> getActiveSession(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return sessionService.getActiveSession(currentUser.id())
            .map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/{id}/status")
    @Operation(summary = "Get status and sync timestamps for a sleep session")
    public ResponseEntity<SessionStatusResponse> getSessionStatus(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @PathVariable Long id
    ) {
        return ResponseEntity.ok(sessionService.getSessionStatus(currentUser.id(), id));
    }

    @GetMapping("/{id}/live-latest")
    @Operation(summary = "Get the latest merged epoch snapshot for a sleep session")
    public ResponseEntity<LiveLatestResponse> getLiveLatest(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @PathVariable Long id
    ) {
        return ResponseEntity.ok(sessionService.getLiveLatest(currentUser.id(), id));
    }

    @PostMapping("/{id}/stop")
    @Operation(summary = "Stop a session, transition to ANALYZING, and queue STOP for both units")
    public ResponseEntity<SessionResponse> stopSession(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @PathVariable Long id
    ) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(sessionService.stopSession(currentUser.id(), id));
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel an active session and clear or stop queued device commands")
    public ResponseEntity<SessionResponse> cancelSession(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @PathVariable Long id
    ) {
        return ResponseEntity.ok(sessionService.cancelSession(currentUser.id(), id));
    }

    @PostMapping("/{id}/reanalyze")
    @Operation(summary = "Queue a new ML analysis for a completed, insufficient-data, or failed session")
    @ApiResponse(responseCode = "202", description = "Reanalysis queued")
    @ApiResponse(responseCode = "404", description = "Session not found")
    @ApiResponse(responseCode = "409", description = "Session is active, analyzing, or cancelled")
    public ResponseEntity<SessionResponse> reanalyzeSession(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @PathVariable Long id
    ) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
            .body(sessionService.reanalyzeSession(currentUser.id(), id));
    }
}
