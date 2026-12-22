package com.yasirkhan.sa.controller;

import com.yasirkhan.sa.dto.HypnogramResponse;
import com.yasirkhan.sa.dto.SessionReportResponse;
import com.yasirkhan.sa.security.AuthenticatedUser;
import com.yasirkhan.sa.service.ReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reports")
@Tag(name = "Reports", description = "Sleep reports and epoch-series data for charts")
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/latest")
    @Operation(summary = "Get the latest completed sleep report for the current user")
    public ResponseEntity<SessionReportResponse> getLatestReport(
        @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ResponseEntity.ok(reportService.getLatestReport(currentUser.id()));
    }

    @GetMapping("/sessions/{id}")
    @Operation(summary = "Get the report for one owned sleep session")
    public ResponseEntity<SessionReportResponse> getSessionReport(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @PathVariable Long id
    ) {
        return ResponseEntity.ok(reportService.getSessionReport(currentUser.id(), id));
    }

    @GetMapping("/sessions/{id}/hypnogram")
    @Operation(summary = "Get merged telemetry and prediction series for one owned sleep session")
    public ResponseEntity<HypnogramResponse> getHypnogram(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @PathVariable Long id
    ) {
        return ResponseEntity.ok(reportService.getHypnogram(currentUser.id(), id));
    }
}
