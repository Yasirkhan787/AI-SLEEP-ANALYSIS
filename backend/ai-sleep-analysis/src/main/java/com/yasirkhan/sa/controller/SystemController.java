package com.yasirkhan.sa.controller;

import com.yasirkhan.sa.client.MlServiceClient;
import com.yasirkhan.sa.dto.HealthResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import javax.sql.DataSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/system")
@Tag(name = "System", description = "Service health endpoints")
public class SystemController {

    private final DataSource dataSource;
    private final MlServiceClient mlServiceClient;

    public SystemController(DataSource dataSource, MlServiceClient mlServiceClient) {
        this.dataSource = dataSource;
        this.mlServiceClient = mlServiceClient;
    }

    @GetMapping("/health")
    @SecurityRequirements
    @Operation(summary = "Check API, database, and ML service health")
    public ResponseEntity<HealthResponse> health() {
        boolean dbUp = isDatabaseUp();
        boolean mlUp = mlServiceClient.isHealthy();
        String status = !dbUp ? "DOWN" : (mlUp ? "UP" : "DEGRADED");
        HealthResponse response = new HealthResponse(
            status,
            dbUp ? "UP" : "DOWN",
            mlUp ? "UP" : "DOWN",
            Instant.now()
        );
        return ResponseEntity.status(dbUp ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(response);
    }

    private boolean isDatabaseUp() {
        try (Connection connection = dataSource.getConnection()) {
            return connection.isValid(2);
        } catch (SQLException ex) {
            return false;
        }
    }
}
