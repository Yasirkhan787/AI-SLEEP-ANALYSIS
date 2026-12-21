package com.yasirkhan.sa.controller;

import com.yasirkhan.sa.config.OpenApiConfig;
import com.yasirkhan.sa.dto.DeviceAckRequest;
import com.yasirkhan.sa.dto.DeviceAckResponse;
import com.yasirkhan.sa.dto.DeviceCommandResponse;
import com.yasirkhan.sa.dto.IotHeartbeatRequest;
import com.yasirkhan.sa.dto.IotHeartbeatResponse;
import com.yasirkhan.sa.dto.TelemetryIngestResponse;
import com.yasirkhan.sa.security.AuthenticatedDevice;
import com.yasirkhan.sa.service.IotService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/iot")
@Tag(name = "IoT", description = "ESP32-C3 device heartbeat, commands, acknowledgements, and telemetry ingestion")
@SecurityRequirements({
    @SecurityRequirement(name = OpenApiConfig.DEVICE_UID_SCHEME),
    @SecurityRequirement(name = OpenApiConfig.DEVICE_KEY_SCHEME)
})
public class IotController {

    private final IotService iotService;

    public IotController(IotService iotService) {
        this.iotService = iotService;
    }

    @PostMapping("/heartbeat")
    @Operation(summary = "Update device heartbeat and return UTC server time and pending command")
    public ResponseEntity<IotHeartbeatResponse> heartbeat(
        @AuthenticationPrincipal AuthenticatedDevice device,
        @Valid @RequestBody(required = false) IotHeartbeatRequest request
    ) {
        return ResponseEntity.ok(iotService.heartbeat(device, request));
    }

    @GetMapping("/devices/{uid}/command")
    @Operation(summary = "Poll the pending command for the authenticated device")
    public ResponseEntity<DeviceCommandResponse> getCommand(
        @AuthenticationPrincipal AuthenticatedDevice device,
        @PathVariable String uid
    ) {
        return ResponseEntity.ok(iotService.getCommand(device, uid));
    }

    @PostMapping("/devices/{uid}/ack")
    @Operation(summary = "Acknowledge a START or STOP command for the authenticated device")
    public ResponseEntity<DeviceAckResponse> ackCommand(
        @AuthenticationPrincipal AuthenticatedDevice device,
        @PathVariable String uid,
        @Valid @RequestBody DeviceAckRequest request
    ) {
        return ResponseEntity.ok(iotService.ackCommand(device, uid, request));
    }

    @PostMapping("/telemetry/wristband")
    @Operation(summary = "Upload one wristband epoch (WRISTBAND devices only)")
    public ResponseEntity<TelemetryIngestResponse> ingestWristband(
        @AuthenticationPrincipal AuthenticatedDevice device,
        @RequestBody JsonNode payload
    ) {
        return ResponseEntity.ok(iotService.ingestWristband(device, payload));
    }

    @PostMapping("/telemetry/hub")
    @Operation(summary = "Upload one bedside hub epoch (BEDSIDE_HUB devices only)")
    public ResponseEntity<TelemetryIngestResponse> ingestHub(
        @AuthenticationPrincipal AuthenticatedDevice device,
        @RequestBody JsonNode payload
    ) {
        return ResponseEntity.ok(iotService.ingestHub(device, payload));
    }

    @PostMapping("/telemetry/batch")
    @Operation(summary = "Upload a batch of epochs for the authenticated device's sensor type")
    public ResponseEntity<TelemetryIngestResponse> ingestBatch(
        @AuthenticationPrincipal AuthenticatedDevice device,
        @RequestBody JsonNode payload
    ) {
        return ResponseEntity.ok(iotService.ingestBatch(device, payload));
    }
}
