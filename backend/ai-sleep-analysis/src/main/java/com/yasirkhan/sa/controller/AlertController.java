package com.yasirkhan.sa.controller;

import com.yasirkhan.sa.dto.AlertResponse;
import com.yasirkhan.sa.security.AuthenticatedUser;
import com.yasirkhan.sa.service.AlertService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/alerts")
@Tag(name = "Alerts", description = "Disorder risk alerts and read state")
public class AlertController {

    private final AlertService alertService;

    public AlertController(AlertService alertService) {
        this.alertService = alertService;
    }

    @GetMapping
    @Operation(summary = "List the current user's alerts, optionally filtered to unread only")
    public ResponseEntity<List<AlertResponse>> listAlerts(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @RequestParam(required = false) Boolean unread
    ) {
        return ResponseEntity.ok(alertService.listAlerts(currentUser.id(), unread));
    }

    @PatchMapping("/{id}/read")
    @Operation(summary = "Mark an owned alert as read")
    public ResponseEntity<AlertResponse> markRead(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @PathVariable Long id
    ) {
        return ResponseEntity.ok(alertService.markRead(currentUser.id(), id));
    }
}
