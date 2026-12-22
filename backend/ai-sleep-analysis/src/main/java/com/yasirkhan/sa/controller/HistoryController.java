package com.yasirkhan.sa.controller;

import com.yasirkhan.sa.dto.HistorySummaryResponse;
import com.yasirkhan.sa.dto.PagedResponse;
import com.yasirkhan.sa.dto.SessionHistoryItemResponse;
import com.yasirkhan.sa.security.AuthenticatedUser;
import com.yasirkhan.sa.service.HistoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/history")
@Tag(name = "History", description = "Paginated session history and trend summaries")
public class HistoryController {

    private final HistoryService historyService;

    public HistoryController(HistoryService historyService) {
        this.historyService = historyService;
    }

    @GetMapping("/sessions")
    @Operation(summary = "List the current user's sleep sessions, newest first")
    public ResponseEntity<PagedResponse<SessionHistoryItemResponse>> getSessions(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(historyService.getSessions(currentUser.id(), page, size));
    }

    @GetMapping("/summary")
    @Operation(summary = "Get a completed-session summary and trend for day, week, or month")
    public ResponseEntity<HistorySummaryResponse> getSummary(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @RequestParam(required = false) String range
    ) {
        return ResponseEntity.ok(historyService.getSummary(currentUser.id(), range));
    }
}
