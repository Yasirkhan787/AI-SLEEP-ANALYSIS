package com.yasirkhan.sa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yasirkhan.sa.config.JwtProperties;
import com.yasirkhan.sa.entity.Device;
import com.yasirkhan.sa.entity.DeviceStatus;
import com.yasirkhan.sa.entity.RefreshToken;
import com.yasirkhan.sa.repository.DeviceRepository;
import com.yasirkhan.sa.repository.RefreshTokenRepository;
import com.yasirkhan.sa.security.TokenHashingService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class Step3AuthProfileDeviceIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private DeviceRepository deviceRepository;

    @Autowired
    private TokenHashingService tokenHashingService;

    @Autowired
    private JwtProperties jwtProperties;

    private record AuthTokens(Long userId, String email, String accessToken, String refreshToken) {
    }

    private AuthTokens registerUser(String name, String password) throws Exception {
        String email = "step3-" + UUID.randomUUID() + "@example.com";
        String body = objectMapper.writeValueAsString(Map.of(
            "name", name,
            "email", email,
            "password", password,
            "targetSleepMinutes", 480,
            "timezone", "UTC"
        ));

        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.accessToken").isString())
            .andExpect(jsonPath("$.refreshToken").isString())
            .andExpect(jsonPath("$.user.email").value(email))
            .andExpect(jsonPath("$.user.passwordHash").doesNotExist())
            .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return new AuthTokens(
            json.get("user").get("id").asLong(),
            email,
            json.get("accessToken").asString(),
            json.get("refreshToken").asString()
        );
    }

    @Test
    void registerLoginRefreshRotateAndLogoutFlow() throws Exception {
        AuthTokens registered = registerUser("Alice", "StrongPass123!");

        // Duplicate email (case-insensitive) -> 409 ProblemDetail
        mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "name", "Alice Duplicate",
                    "email", registered.email().toUpperCase(),
                    "password", "StrongPass123!"
                ))))
            .andExpect(status().isConflict())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(409))
            .andExpect(jsonPath("$.title").value("Conflict"));

        // Validation error -> 400 ProblemDetail with field errors
        mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "name", "",
                    "email", "not-an-email",
                    "password", "short"
                ))))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.errors.name").exists())
            .andExpect(jsonPath("$.errors.email").exists())
            .andExpect(jsonPath("$.errors.password").exists());

        // DB stores SHA-256 hash, never plaintext refresh token
        String initialHash = tokenHashingService.sha256Hex(registered.refreshToken());
        assertThat(refreshTokenRepository.findByTokenHash(registered.refreshToken())).isEmpty();
        RefreshToken savedInitial = refreshTokenRepository.findByTokenHash(initialHash).orElseThrow();
        assertThat(savedInitial.getRevokedAt()).isNull();

        // Login with uppercase email -> 200
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", registered.email().toUpperCase(),
                    "password", "StrongPass123!"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accessToken").isString())
            .andExpect(jsonPath("$.refreshToken").isString())
            .andReturn();
        JsonNode loginJson = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String secondRefreshToken = loginJson.get("refreshToken").asString();
        String secondAccessToken = loginJson.get("accessToken").asString();

        // Wrong password -> 401 ProblemDetail
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", registered.email(),
                    "password", "WrongPassword!"
                ))))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(401));

        // Refresh rotates initial token -> new tokens issued, old token rejected
        MvcResult refreshResult = mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "refreshToken", registered.refreshToken()
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accessToken").isString())
            .andExpect(jsonPath("$.refreshToken").isString())
            .andReturn();
        String rotatedRefreshToken = objectMapper.readTree(refreshResult.getResponse().getContentAsString())
            .get("refreshToken").asString();
        assertThat(rotatedRefreshToken).isNotEqualTo(registered.refreshToken());

        mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "refreshToken", registered.refreshToken()
                ))))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(401));

        // Logout requires JWT -> 401 without Authorization header
        mockMvc.perform(post("/api/v1/auth/logout"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(401));

        // Logout with specific refreshToken revokes only that token
        mockMvc.perform(post("/api/v1/auth/logout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + secondAccessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "refreshToken", rotatedRefreshToken
                ))))
            .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "refreshToken", rotatedRefreshToken
                ))))
            .andExpect(status().isUnauthorized());

        // Logout with empty body revokes all remaining active refresh tokens cleanly (204)
        mockMvc.perform(post("/api/v1/auth/logout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + secondAccessToken))
            .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "refreshToken", secondRefreshToken
                ))))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void profileUpdateAndPasswordChangeRevokeRefreshTokens() throws Exception {
        AuthTokens user = registerUser("Bob", "InitialPass123!");

        mockMvc.perform(get("/api/v1/users/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("Bob"))
            .andExpect(jsonPath("$.email").value(user.email()))
            .andExpect(jsonPath("$.targetSleepMinutes").value(480))
            .andExpect(jsonPath("$.timezone").value("UTC"))
            .andExpect(jsonPath("$.passwordHash").doesNotExist());

        // Update profile
        mockMvc.perform(put("/api/v1/users/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "name", "Bob Updated",
                    "targetSleepMinutes", 450,
                    "timezone", "Asia/Karachi"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("Bob Updated"))
            .andExpect(jsonPath("$.targetSleepMinutes").value(450))
            .andExpect(jsonPath("$.timezone").value("Asia/Karachi"));

        // Invalid timezone -> 400 ProblemDetail
        mockMvc.perform(put("/api/v1/users/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "name", "Bob Updated",
                    "targetSleepMinutes", 450,
                    "timezone", "Mars/Olympus_Mons"
                ))))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(400));

        // Wrong current password -> 401 ProblemDetail
        mockMvc.perform(put("/api/v1/users/me/password")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "currentPassword", "WrongCurrentPass!",
                    "newPassword", "NewStrongPass456!"
                ))))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(401));

        // Successful password change revokes existing refresh tokens
        mockMvc.perform(put("/api/v1/users/me/password")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "currentPassword", "InitialPass123!",
                    "newPassword", "NewStrongPass456!"
                ))))
            .andExpect(status().isNoContent());

        // Old refresh token is now revoked (same transaction cache cleared properly)
        String oldHash = tokenHashingService.sha256Hex(user.refreshToken());
        assertThat(refreshTokenRepository.findByTokenHash(oldHash).orElseThrow().getRevokedAt()).isNotNull();

        mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "refreshToken", user.refreshToken()
                ))))
            .andExpect(status().isUnauthorized());

        // Old password fails, new password succeeds
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", user.email(),
                    "password", "InitialPass123!"
                ))))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", user.email(),
                    "password", "NewStrongPass456!"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accessToken").isString());
    }

    @Test
    void devicePairListReadinessDeleteAndCrossUserIsolation() throws Exception {
        AuthTokens alice = registerUser("Alice", "StrongPass123!");
        AuthTokens bob = registerUser("Bob", "StrongPass123!");

        String wbUid = "WB-" + UUID.randomUUID();
        String hubUid = "HUB-" + UUID.randomUUID();

        // Pair wristband
        MvcResult wbPair = mockMvc.perform(post("/api/v1/devices/pair")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "deviceUid", wbUid,
                    "deviceType", "WRISTBAND",
                    "label", "Alice Band",
                    "firmwareVersion", "1.0.0"
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.deviceUid").value(wbUid))
            .andExpect(jsonPath("$.deviceType").value("WRISTBAND"))
            .andExpect(jsonPath("$.status").value("OFFLINE"))
            .andExpect(jsonPath("$.deviceKey").isString())
            .andReturn();

        JsonNode wbJson = objectMapper.readTree(wbPair.getResponse().getContentAsString());
        long wbId = wbJson.get("id").asLong();
        String rawWbKey = wbJson.get("deviceKey").asString();

        // Verify key_hash is SHA-256 of raw key (never plaintext)
        Device wbEntity = deviceRepository.findById(wbId).orElseThrow();
        assertThat(wbEntity.getKeyHash()).isNotEqualTo(rawWbKey);
        assertThat(wbEntity.getKeyHash()).isEqualTo(tokenHashingService.sha256Hex(rawWbKey));

        // Duplicate UID -> 409 ProblemDetail
        mockMvc.perform(post("/api/v1/devices/pair")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "deviceUid", wbUid,
                    "deviceType", "WRISTBAND"
                ))))
            .andExpect(status().isConflict())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(409));

        // Pair bedside hub
        MvcResult hubPair = mockMvc.perform(post("/api/v1/devices/pair")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "deviceUid", hubUid,
                    "deviceType", "BEDSIDE_HUB",
                    "label", "Alice Hub"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        long hubId = objectMapper.readTree(hubPair.getResponse().getContentAsString()).get("id").asLong();
        Device hubEntity = deviceRepository.findById(hubId).orElseThrow();

        // List devices never exposes keyHash or deviceKey
        mockMvc.perform(get("/api/v1/devices")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].keyHash").doesNotExist())
            .andExpect(jsonPath("$[0].deviceKey").doesNotExist());

        // Cross-user isolation: Bob sees 0 devices and gets 404 deleting Alice's device
        mockMvc.perform(get("/api/v1/devices")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(delete("/api/v1/devices/{id}", wbId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.accessToken()))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(404));

        // Readiness: offline initially -> false
        mockMvc.perform(get("/api/v1/devices/readiness")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ready").value(false))
            .andExpect(jsonPath("$.wristbandOnline").value(false))
            .andExpect(jsonPath("$.bedsideHubOnline").value(false))
            .andExpect(jsonPath("$.thresholdSeconds").value(45));

        // Wristband recent (10s ago), hub stale (60s ago) -> ready=false, stale hub shown OFFLINE
        Instant now = Instant.now();
        wbEntity.setStatus(DeviceStatus.ONLINE);
        wbEntity.setLastSeenAt(now.minusSeconds(10));
        hubEntity.setStatus(DeviceStatus.ONLINE);
        hubEntity.setLastSeenAt(now.minusSeconds(60));
        deviceRepository.saveAndFlush(wbEntity);
        deviceRepository.saveAndFlush(hubEntity);

        mockMvc.perform(get("/api/v1/devices/readiness")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ready").value(false))
            .andExpect(jsonPath("$.wristbandOnline").value(true))
            .andExpect(jsonPath("$.bedsideHubOnline").value(false));

        // Both online within 45s -> ready=true
        hubEntity.setLastSeenAt(now.minusSeconds(5));
        deviceRepository.saveAndFlush(hubEntity);

        mockMvc.perform(get("/api/v1/devices/readiness")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ready").value(true))
            .andExpect(jsonPath("$.wristbandOnline").value(true))
            .andExpect(jsonPath("$.bedsideHubOnline").value(true));

        // Owner deletes wristband -> 204, second delete -> 404
        mockMvc.perform(delete("/api/v1/devices/{id}", wbId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isNoContent());

        mockMvc.perform(delete("/api/v1/devices/{id}", wbId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isNotFound());
    }

    @Test
    void invalidAndExpiredTokensReturn401ProblemDetail() throws Exception {
        // Missing token
        mockMvc.perform(get("/api/v1/users/me"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(401));

        // Malformed token
        mockMvc.perform(get("/api/v1/users/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer not.a.valid.jwt"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(401));

        // Expired token signed with real key
        SecretKey key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtProperties.getSecret()));
        Instant past = Instant.now().minusSeconds(120);
        String expiredToken = Jwts.builder()
            .subject("1")
            .claim("email", "expired@example.com")
            .issuedAt(Date.from(past.minusSeconds(60)))
            .expiration(Date.from(past))
            .signWith(key, Jwts.SIG.HS256)
            .compact();

        mockMvc.perform(get("/api/v1/users/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(401))
            .andExpect(jsonPath("$.detail").value("Access token has expired."));
    }

    @Test
    void publicHealthAndSwaggerOpenApiEndpointsAreAccessibleWithoutJwt() throws Exception {
        MvcResult healthResult = mockMvc.perform(get("/api/v1/system/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.database").value("UP"))
            .andExpect(jsonPath("$.ml").isString())
            .andExpect(jsonPath("$.timestamp").isString())
            .andReturn();
        JsonNode health = objectMapper.readTree(healthResult.getResponse().getContentAsString());
        String mlStatus = health.get("ml").asString();
        assertThat(mlStatus).isIn("UP", "DOWN");
        assertThat(health.get("status").asString()).isEqualTo("UP".equals(mlStatus) ? "UP" : "DEGRADED");

        mockMvc.perform(get("/v3/api-docs"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.openapi").isString())
            .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.type").value("http"))
            .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
            .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.bearerFormat").value("JWT"));

        MvcResult swaggerHtml = mockMvc.perform(get("/swagger-ui.html")).andReturn();
        assertThat(swaggerHtml.getResponse().getStatus()).isIn(200, 302);

        mockMvc.perform(get("/swagger-ui/index.html"))
            .andExpect(status().isOk());
    }
}
