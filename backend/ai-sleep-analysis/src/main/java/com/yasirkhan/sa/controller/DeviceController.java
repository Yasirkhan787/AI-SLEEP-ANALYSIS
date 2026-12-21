package com.yasirkhan.sa.controller;

import com.yasirkhan.sa.dto.DeviceReadinessResponse;
import com.yasirkhan.sa.dto.DeviceResponse;
import com.yasirkhan.sa.dto.PairDeviceRequest;
import com.yasirkhan.sa.dto.PairDeviceResponse;
import com.yasirkhan.sa.security.AuthenticatedUser;
import com.yasirkhan.sa.service.DeviceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/devices")
@Tag(name = "Devices", description = "ESP32-C3 device pairing, listing, readiness, and removal")
public class DeviceController {

    private final DeviceService deviceService;

    public DeviceController(DeviceService deviceService) {
        this.deviceService = deviceService;
    }

    @PostMapping("/pair")
    @Operation(summary = "Pair a device and return its plaintext device key once")
    public ResponseEntity<PairDeviceResponse> pairDevice(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @Valid @RequestBody PairDeviceRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(deviceService.pairDevice(currentUser.id(), request));
    }

    @GetMapping
    @Operation(summary = "List devices belonging to the current user")
    public ResponseEntity<List<DeviceResponse>> listDevices(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(deviceService.listDevices(currentUser.id()));
    }

    @GetMapping("/readiness")
    @Operation(summary = "Check whether an online wristband and bedside hub are ready")
    public ResponseEntity<DeviceReadinessResponse> readiness(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(deviceService.checkReadiness(currentUser.id()));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Unpair and remove a device owned by the current user")
    public ResponseEntity<Void> deleteDevice(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @PathVariable Long id
    ) {
        deviceService.deleteDevice(currentUser.id(), id);
        return ResponseEntity.noContent().build();
    }
}
