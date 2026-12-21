package com.yasirkhan.sa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yasirkhan.sa.entity.Device;
import com.yasirkhan.sa.entity.DeviceStatus;
import com.yasirkhan.sa.entity.DeviceType;
import com.yasirkhan.sa.entity.InvalidReadingLog;
import com.yasirkhan.sa.entity.SessionEpoch;
import com.yasirkhan.sa.entity.SessionStatus;
import com.yasirkhan.sa.entity.SleepSession;
import com.yasirkhan.sa.repository.DeviceRepository;
import com.yasirkhan.sa.repository.InvalidReadingLogRepository;
import com.yasirkhan.sa.repository.RefreshTokenRepository;
import com.yasirkhan.sa.repository.SessionEpochRepository;
import com.yasirkhan.sa.repository.SleepSessionRepository;
import com.yasirkhan.sa.repository.UserRepository;
import com.yasirkhan.sa.scheduler.WatchdogScheduler;
import com.yasirkhan.sa.service.SessionAnalysisDispatcher;
import com.yasirkhan.sa.service.SessionAnalysisHook;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "app.scheduler.watchdog-delay-ms=3600000")
@AutoConfigureMockMvc
class Step4SessionIotIntegrationTest {

    static class MutableClock extends Clock {
        private final AtomicReference<Instant> current =
            new AtomicReference<>(Instant.parse("2026-12-21T01:00:00Z"));
        private final ZoneId zone = ZoneOffset.UTC;

        void set(Instant instant) {
            current.set(instant);
        }

        void plusSeconds(long seconds) {
            current.updateAndGet(t -> t.plusSeconds(seconds));
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    static class RecordingAnalysisHook implements SessionAnalysisHook {
        final List<Long> triggeredSessionIds = new CopyOnWriteArrayList<>();
        final AtomicBoolean sawActiveTransaction = new AtomicBoolean(false);
        final AtomicBoolean sawBoundDataSource = new AtomicBoolean(false);
        private final DataSource dataSource;

        RecordingAnalysisHook(DataSource dataSource) {
            this.dataSource = dataSource;
        }

        @Override
        public void onDrainComplete(Long sessionId) {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                sawActiveTransaction.set(true);
            }
            if (TransactionSynchronizationManager.hasResource(dataSource)) {
                sawBoundDataSource.set(true);
            }
            triggeredSessionIds.add(sessionId);
        }

        void clear() {
            triggeredSessionIds.clear();
            sawActiveTransaction.set(false);
            sawBoundDataSource.set(false);
        }
    }

    @TestConfiguration
    static class Step4TestConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }

        @Bean
        @Primary
        RecordingAnalysisHook recordingAnalysisHook(DataSource dataSource) {
            return new RecordingAnalysisHook(dataSource);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MutableClock testClock;

    @Autowired
    private RecordingAnalysisHook recordingHook;

    @Autowired
    private SessionAnalysisDispatcher analysisDispatcher;

    @Autowired
    private WatchdogScheduler watchdogScheduler;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private DeviceRepository deviceRepository;

    @Autowired
    private SleepSessionRepository sessionRepository;

    @Autowired
    private SessionEpochRepository epochRepository;

    @Autowired
    private InvalidReadingLogRepository invalidReadingLogRepository;

    private final List<Long> createdUserIds = new ArrayList<>();
    private final List<Long> createdSessionIds = new ArrayList<>();

    private record UserAuth(Long userId, String accessToken) {
    }

    private record PairedDevice(Long id, String uid, String key, DeviceType type) {
    }

    @BeforeEach
    void resetClockAndHook() {
        testClock.set(Instant.parse("2026-12-21T01:00:00Z"));
        recordingHook.clear();
        createdUserIds.clear();
        createdSessionIds.clear();
    }

    @AfterEach
    void cleanupTestRows() {
        for (Long sessionId : createdSessionIds) {
            analysisDispatcher.reset(sessionId);
            invalidReadingLogRepository.deleteAll(
                invalidReadingLogRepository.findBySessionIdOrderByCreatedAtAsc(sessionId)
            );
            epochRepository.deleteAll(epochRepository.findBySessionIdOrderByEpochIndexAsc(sessionId));
        }
        for (Long userId : createdUserIds) {
            for (Device device : deviceRepository.findByUserId(userId)) {
                device.setPendingCommand(null);
                device.setPendingSession(null);
                deviceRepository.saveAndFlush(device);
            }
            List<SleepSession> sessions = sessionRepository.findByUserIdOrderByStartedAtDesc(userId);
            for (SleepSession session : sessions) {
                analysisDispatcher.reset(session.getId());
                invalidReadingLogRepository.deleteAll(
                    invalidReadingLogRepository.findBySessionIdOrderByCreatedAtAsc(session.getId())
                );
                epochRepository.deleteAll(epochRepository.findBySessionIdOrderByEpochIndexAsc(session.getId()));
            }
            sessionRepository.deleteAll(sessions);
            deviceRepository.deleteAll(deviceRepository.findByUserId(userId));
            refreshTokenRepository.deleteAll(
                refreshTokenRepository.findAll().stream()
                    .filter(rt -> rt.getUser().getId().equals(userId))
                    .toList()
            );
            userRepository.deleteById(userId);
        }
    }

    private UserAuth registerUser(String name) throws Exception {
        String email = "step4-" + UUID.randomUUID() + "@example.com";
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "name", name,
                    "email", email,
                    "password", "StrongPass123!",
                    "targetSleepMinutes", 480,
                    "timezone", "UTC"
                ))))
            .andExpect(status().isCreated())
            .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        Long userId = json.get("user").get("id").asLong();
        createdUserIds.add(userId);
        return new UserAuth(userId, json.get("accessToken").asString());
    }

    private PairedDevice pairDevice(String token, DeviceType type) throws Exception {
        String uid = (type == DeviceType.WRISTBAND ? "WB-" : "HUB-") + UUID.randomUUID().toString().substring(0, 8);
        MvcResult result = mockMvc.perform(post("/api/v1/devices/pair")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "deviceUid", uid,
                    "deviceType", type.name(),
                    "label", "Test " + type.name(),
                    "firmwareVersion", "1.0.0"
                ))))
            .andExpect(status().isCreated())
            .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return new PairedDevice(
            json.get("id").asLong(),
            json.get("deviceUid").asString(),
            json.get("deviceKey").asString(),
            type
        );
    }

    private void sendHeartbeat(PairedDevice device, int battery, int rssi) throws Exception {
        mockMvc.perform(post("/api/v1/iot/heartbeat")
                .header("X-Device-Uid", device.uid())
                .header("X-Device-Key", device.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "batteryPct", battery,
                    "signalRssi", rssi,
                    "firmwareVersion", "1.0.1"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.epochDurationSec").value(30));
    }

    private Long startSession(String token) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/sessions/start")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("CREATED"))
            .andReturn();
        Long id = objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
        createdSessionIds.add(id);
        return id;
    }

    @Test
    void deviceAuthAndAuthorizationBoundariesAreEnforced() throws Exception {
        UserAuth alice = registerUser("Alice");
        UserAuth bob = registerUser("Bob");
        PairedDevice aliceWb = pairDevice(alice.accessToken(), DeviceType.WRISTBAND);
        PairedDevice aliceHub = pairDevice(alice.accessToken(), DeviceType.BEDSIDE_HUB);
        PairedDevice bobWb = pairDevice(bob.accessToken(), DeviceType.WRISTBAND);
        PairedDevice bobHub = pairDevice(bob.accessToken(), DeviceType.BEDSIDE_HUB);

        sendHeartbeat(aliceWb, 90, -50);
        sendHeartbeat(aliceHub, 100, -45);
        sendHeartbeat(bobWb, 85, -55);
        sendHeartbeat(bobHub, 100, -49);
        Long bobSessionId = startSession(bob.accessToken());

        // Missing headers -> 401 ProblemDetail
        mockMvc.perform(post("/api/v1/iot/heartbeat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Wrong key -> 401 ProblemDetail
        mockMvc.perform(post("/api/v1/iot/heartbeat")
                .header("X-Device-Uid", aliceWb.uid())
                .header("X-Device-Key", "wrong-key-value")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // JWT cannot access /iot/** -> 401 ProblemDetail
        mockMvc.perform(get("/api/v1/iot/devices/" + aliceWb.uid() + "/command")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Device headers cannot access user /sessions/** -> 401 ProblemDetail
        mockMvc.perform(get("/api/v1/sessions/active")
                .header("X-Device-Uid", aliceWb.uid())
                .header("X-Device-Key", aliceWb.key()))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Path UID mismatch on /command and /ack -> 403 ProblemDetail
        mockMvc.perform(get("/api/v1/iot/devices/" + aliceHub.uid() + "/command")
                .header("X-Device-Uid", aliceWb.uid())
                .header("X-Device-Key", aliceWb.key()))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/iot/devices/" + aliceHub.uid() + "/ack")
                .header("X-Device-Uid", aliceWb.uid())
                .header("X-Device-Key", aliceWb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "command", "START",
                    "sessionId", bobSessionId
                ))))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Cross-user session access -> 404 ProblemDetail (for both user JWT and device)
        mockMvc.perform(get("/api/v1/sessions/" + bobSessionId + "/status")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(get("/api/v1/sessions/" + bobSessionId + "/live-latest")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/iot/telemetry/wristband")
                .header("X-Device-Uid", aliceWb.uid())
                .header("X-Device-Key", aliceWb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sessionId", bobSessionId,
                    "epochIndex", 0,
                    "hrMean", 62.0
                ))))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Cross-type endpoint writes -> 403 ProblemDetail
        mockMvc.perform(post("/api/v1/iot/telemetry/hub")
                .header("X-Device-Uid", aliceWb.uid())
                .header("X-Device-Key", aliceWb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sessionId", bobSessionId,
                    "epochIndex", 0,
                    "roomTemp", 21.0
                ))))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/iot/telemetry/wristband")
                .header("X-Device-Uid", aliceHub.uid())
                .header("X-Device-Key", aliceHub.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sessionId", bobSessionId,
                    "epochIndex", 0,
                    "hrMean", 62.0
                ))))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Cross-type fields inside own endpoint & batch -> 403 ProblemDetail
        mockMvc.perform(post("/api/v1/iot/telemetry/wristband")
                .header("X-Device-Uid", aliceWb.uid())
                .header("X-Device-Key", aliceWb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sessionId", bobSessionId,
                    "epochIndex", 0,
                    "hrMean", 62.0,
                    "humidity", 45.0
                ))))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/iot/telemetry/batch")
                .header("X-Device-Uid", aliceWb.uid())
                .header("X-Device-Key", aliceWb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "hub", List.of(Map.of("sessionId", bobSessionId, "epochIndex", 0, "roomTemp", 21.0))
                ))))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Empty batch -> 400 ProblemDetail
        mockMvc.perform(post("/api/v1/iot/telemetry/batch")
                .header("X-Device-Uid", aliceWb.uid())
                .header("X-Device-Key", aliceWb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"wristband\":[],\"hub\":[]}"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void startAckMergeValidationBatchIdempotencyAndLiveLatestFlow() throws Exception {
        UserAuth user = registerUser("Carol");
        PairedDevice wb = pairDevice(user.accessToken(), DeviceType.WRISTBAND);
        PairedDevice hub = pairDevice(user.accessToken(), DeviceType.BEDSIDE_HUB);

        // No active session -> 204
        mockMvc.perform(get("/api/v1/sessions/active")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isNoContent());

        // Start fails 409 when devices are offline
        mockMvc.perform(post("/api/v1/sessions/start")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isConflict());

        // Only wristband online -> still 409
        sendHeartbeat(wb, 90, -50);
        mockMvc.perform(post("/api/v1/sessions/start")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isConflict());

        // Both online -> 201 CREATED
        sendHeartbeat(hub, 100, -47);
        Long sessionId = startSession(user.accessToken());

        // Second active start -> 409
        mockMvc.perform(post("/api/v1/sessions/start")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isConflict());

        // GET /active returns CREATED session; live-latest returns 200 with null latestEpoch
        mockMvc.perform(get("/api/v1/sessions/active")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(sessionId))
            .andExpect(jsonPath("$.status").value("CREATED"));

        mockMvc.perform(get("/api/v1/sessions/" + sessionId + "/live-latest")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.epochCount").value(0))
            .andExpect(jsonPath("$.latestEpoch").doesNotExist());

        // Poll command returns START + pendingSessionId + sessionStartedAt
        mockMvc.perform(get("/api/v1/iot/devices/" + wb.uid() + "/command")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.pendingCommand").value("START"))
            .andExpect(jsonPath("$.pendingSessionId").value(sessionId))
            .andExpect(jsonPath("$.sessionStartedAt").isString())
            .andExpect(jsonPath("$.epochDurationSec").value(30));

        // First START ack moves CREATED -> MONITORING and stamps wb sync time
        mockMvc.perform(post("/api/v1/iot/devices/" + wb.uid() + "/ack")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "command", "START",
                    "sessionId", sessionId
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sessionStatus").value("MONITORING"));

        // Hub acks START -> clears command
        mockMvc.perform(post("/api/v1/iot/devices/" + hub.uid() + "/ack")
                .header("X-Device-Uid", hub.uid())
                .header("X-Device-Key", hub.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "command", "START",
                    "sessionId", sessionId
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sessionStatus").value("MONITORING"));

        mockMvc.perform(get("/api/v1/iot/devices/" + wb.uid() + "/command")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.pendingCommand").doesNotExist())
            .andExpect(jsonPath("$.pendingSessionId").doesNotExist());

        // Negative epochIndex -> 400
        mockMvc.perform(post("/api/v1/iot/telemetry/wristband")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sessionId", sessionId,
                    "epochIndex", -1,
                    "hrMean", 62.0
                ))))
            .andExpect(status().isBadRequest());

        // Wristband epoch 0 with out-of-range hrMean (250), spo2Min (40), skinTemp (50), activityStd (-0.1)
        mockMvc.perform(post("/api/v1/iot/telemetry/wristband")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sessionId", sessionId,
                    "epochIndex", 0,
                    "hrMean", 250.0,
                    "hrMin", 55.0,
                    "spo2Mean", 97.0,
                    "spo2Min", 40.0,
                    "activityMean", 0.05,
                    "activityStd", -0.1,
                    "skinTemp", 50.0
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.acceptedCount").value(1))
            .andExpect(jsonPath("$.invalidFieldCount").value(4))
            .andExpect(jsonPath("$.epochCount").value(1));

        // Hub merges into epoch 0 with invalid humidity (125) and snoreCount (-2)
        mockMvc.perform(post("/api/v1/iot/telemetry/hub")
                .header("X-Device-Uid", hub.uid())
                .header("X-Device-Key", hub.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sessionId", sessionId,
                    "epochIndex", 0,
                    "roomTemp", 21.0,
                    "humidity", 125.0,
                    "noiseDb", 31.5,
                    "snoreCount", -2,
                    "lightLux", 1.2
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.invalidFieldCount").value(2))
            .andExpect(jsonPath("$.epochCount").value(1));

        // Verify merged epoch preserved valid values and nulled invalid ones
        SessionEpoch epoch0 = epochRepository.findBySessionIdAndEpochIndex(sessionId, 0).orElseThrow();
        assertThat(epoch0.getHrMean()).isNull();
        assertThat(epoch0.getHrMin()).isEqualTo(55.0);
        assertThat(epoch0.getSpo2Mean()).isEqualTo(97.0);
        assertThat(epoch0.getSpo2Min()).isNull();
        assertThat(epoch0.getActivityMean()).isEqualTo(0.05);
        assertThat(epoch0.getActivityStd()).isNull();
        assertThat(epoch0.getSkinTemp()).isNull();
        assertThat(epoch0.getRoomTemp()).isEqualTo(21.0);
        assertThat(epoch0.getHumidity()).isNull();
        assertThat(epoch0.getNoiseDb()).isEqualTo(31.5);
        assertThat(epoch0.getSnoreCount()).isNull();
        assertThat(epoch0.getLightLux()).isEqualTo(1.2);

        List<InvalidReadingLog> logs = invalidReadingLogRepository.findBySessionIdOrderByCreatedAtAsc(sessionId);
        assertThat(logs).hasSize(6);
        assertThat(logs.get(0).getRawJson()).containsEntry("hrMean", 250.0);

        // Batch backfill + duplicate retry must not create duplicate rows or skew epochCount
        String batchJson = objectMapper.writeValueAsString(Map.of(
            "hub", List.of(
                Map.of("sessionId", sessionId, "epochIndex", 1, "roomTemp", 20.5, "humidity", 48.0),
                Map.of("sessionId", sessionId, "epochIndex", 2, "roomTemp", 20.2, "humidity", 49.0)
            )
        ));
        mockMvc.perform(post("/api/v1/iot/telemetry/batch")
                .header("X-Device-Uid", hub.uid())
                .header("X-Device-Key", hub.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(batchJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.epochCount").value(3));

        mockMvc.perform(post("/api/v1/iot/telemetry/batch")
                .header("X-Device-Uid", hub.uid())
                .header("X-Device-Key", hub.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(batchJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.epochCount").value(3));

        assertThat(epochRepository.countBySessionId(sessionId)).isEqualTo(3L);

        // live-latest returns epoch 2 snapshot
        mockMvc.perform(get("/api/v1/sessions/" + sessionId + "/live-latest")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.epochCount").value(3))
            .andExpect(jsonPath("$.latestEpoch.epochIndex").value(2))
            .andExpect(jsonPath("$.latestEpoch.roomTemp").value(20.2));
    }

    @Test
    void watchdogsMarkOfflineAndInterruptedAndResumeOnData() throws Exception {
        UserAuth user = registerUser("Dana");
        PairedDevice wb = pairDevice(user.accessToken(), DeviceType.WRISTBAND);
        PairedDevice hub = pairDevice(user.accessToken(), DeviceType.BEDSIDE_HUB);

        sendHeartbeat(wb, 88, -52);
        sendHeartbeat(hub, 100, -48);
        Long sessionId = startSession(user.accessToken());

        mockMvc.perform(post("/api/v1/iot/devices/" + wb.uid() + "/ack")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "command", "START",
                    "sessionId", sessionId
                ))))
            .andExpect(status().isOk());

        // Advance 46s -> devices go OFFLINE, session remains MONITORING
        testClock.plusSeconds(46);
        assertThat(watchdogScheduler.markOfflineDevices()).isGreaterThanOrEqualTo(2);
        assertThat(watchdogScheduler.markInterruptedSessions()).isZero();

        assertThat(deviceRepository.findById(wb.id()).orElseThrow().getStatus()).isEqualTo(DeviceStatus.OFFLINE);
        assertThat(deviceRepository.findById(hub.id()).orElseThrow().getStatus()).isEqualTo(DeviceStatus.OFFLINE);
        assertThat(sessionRepository.findById(sessionId).orElseThrow().getStatus()).isEqualTo(SessionStatus.MONITORING);

        // Advance another 45s (total 91s without data) -> INTERRUPTED (never auto-analyze)
        testClock.plusSeconds(45);
        assertThat(watchdogScheduler.markInterruptedSessions()).isGreaterThanOrEqualTo(1);
        assertThat(sessionRepository.findById(sessionId).orElseThrow().getStatus()).isEqualTo(SessionStatus.INTERRUPTED);
        assertThat(recordingHook.triggeredSessionIds).isEmpty();

        // Data resumes -> INTERRUPTED returns to MONITORING and device returns ONLINE
        mockMvc.perform(post("/api/v1/iot/telemetry/wristband")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sessionId", sessionId,
                    "epochIndex", 0,
                    "hrMean", 60.0,
                    "activityMean", 0.02
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sessionStatus").value("MONITORING"));

        assertThat(deviceRepository.findById(wb.id()).orElseThrow().getStatus()).isEqualTo(DeviceStatus.ONLINE);
    }

    @Test
    void stopDrainWindowClosesOnDualAckAndFiresHookOnceOutsideTransaction() throws Exception {
        UserAuth user = registerUser("Eve");
        PairedDevice wb = pairDevice(user.accessToken(), DeviceType.WRISTBAND);
        PairedDevice hub = pairDevice(user.accessToken(), DeviceType.BEDSIDE_HUB);

        sendHeartbeat(wb, 90, -50);
        sendHeartbeat(hub, 100, -45);
        Long sessionId = startSession(user.accessToken());

        // Ack START so session is MONITORING
        mockMvc.perform(post("/api/v1/iot/devices/" + wb.uid() + "/ack")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("command", "START", "sessionId", sessionId))))
            .andExpect(status().isOk());

        // Stop -> 202 ANALYZING
        mockMvc.perform(post("/api/v1/sessions/" + sessionId + "/stop")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("ANALYZING"))
            .andExpect(jsonPath("$.endedAt").isString());

        // New session blocked while ANALYZING -> 409
        mockMvc.perform(post("/api/v1/sessions/start")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isConflict());

        // Buffered telemetry still accepted while drain window is open
        mockMvc.perform(post("/api/v1/iot/telemetry/wristband")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sessionId", sessionId, "epochIndex", 0, "hrMean", 61.0
                ))))
            .andExpect(status().isOk());

        // First STOP ack stamps wristbandStopAckAt; duplicate retry keeps original timestamp
        Instant firstAckTime = testClock.instant();
        mockMvc.perform(post("/api/v1/iot/devices/" + wb.uid() + "/ack")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("command", "STOP", "sessionId", sessionId))))
            .andExpect(status().isOk());

        testClock.plusSeconds(10);
        mockMvc.perform(post("/api/v1/iot/devices/" + wb.uid() + "/ack")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("command", "STOP", "sessionId", sessionId))))
            .andExpect(status().isOk());

        assertThat(sessionRepository.findById(sessionId).orElseThrow().getWristbandStopAckAt())
            .isEqualTo(firstAckTime);
        assertThat(recordingHook.triggeredSessionIds).isEmpty();

        // Hub still allowed to upload buffered epoch before its STOP ack
        mockMvc.perform(post("/api/v1/iot/telemetry/hub")
                .header("X-Device-Uid", hub.uid())
                .header("X-Device-Key", hub.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sessionId", sessionId, "epochIndex", 0, "roomTemp", 20.5
                ))))
            .andExpect(status().isOk());

        // Second unit STOP ack closes drain window and fires hook once outside tx
        mockMvc.perform(post("/api/v1/iot/devices/" + hub.uid() + "/ack")
                .header("X-Device-Uid", hub.uid())
                .header("X-Device-Key", hub.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("command", "STOP", "sessionId", sessionId))))
            .andExpect(status().isOk());

        // Uploads now rejected with 409
        mockMvc.perform(post("/api/v1/iot/telemetry/wristband")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sessionId", sessionId, "epochIndex", 1, "hrMean", 62.0
                ))))
            .andExpect(status().isConflict());

        // Repeated watchdog ticks must NOT double-fire hook
        testClock.plusSeconds(65);
        watchdogScheduler.checkExpiredStopDrainWindows();
        watchdogScheduler.checkExpiredStopDrainWindows();

        assertThat(recordingHook.triggeredSessionIds).containsExactly(sessionId);
        assertThat(recordingHook.sawActiveTransaction).isFalse();
        assertThat(recordingHook.sawBoundDataSource).isFalse();
    }

    @Test
    void stopDrainTimeout60sClosesWindowAndCancelClearsOrStopsCommands() throws Exception {
        UserAuth user = registerUser("Frank");
        PairedDevice wb = pairDevice(user.accessToken(), DeviceType.WRISTBAND);
        PairedDevice hub = pairDevice(user.accessToken(), DeviceType.BEDSIDE_HUB);

        // 1. Cancel from CREATED clears queued START commands to null
        sendHeartbeat(wb, 90, -50);
        sendHeartbeat(hub, 100, -45);
        Long cancelledCreatedId = startSession(user.accessToken());

        mockMvc.perform(post("/api/v1/sessions/" + cancelledCreatedId + "/cancel")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(deviceRepository.findById(wb.id()).orElseThrow().getPendingCommand()).isNull();
        assertThat(deviceRepository.findById(wb.id()).orElseThrow().getPendingSession()).isNull();
        assertThat(deviceRepository.findById(hub.id()).orElseThrow().getPendingCommand()).isNull();

        // 2. Start again, stop, and advance 61s without acks -> timeout closes drain window
        Long timeoutSessionId = startSession(user.accessToken());
        mockMvc.perform(post("/api/v1/sessions/" + timeoutSessionId + "/stop")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isAccepted());

        testClock.plusSeconds(61);
        mockMvc.perform(post("/api/v1/iot/telemetry/wristband")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sessionId", timeoutSessionId, "epochIndex", 0, "hrMean", 62.0
                ))))
            .andExpect(status().isConflict());

        assertThat(watchdogScheduler.checkExpiredStopDrainWindows()).isGreaterThanOrEqualTo(1);
        assertThat(watchdogScheduler.checkExpiredStopDrainWindows()).isZero();
        assertThat(recordingHook.triggeredSessionIds).containsExactly(timeoutSessionId);
        assertThat(recordingHook.sawActiveTransaction).isFalse();
        assertThat(recordingHook.sawBoundDataSource).isFalse();

        // 3. Cancel from ANALYZING sets CANCELLED and queues STOP (acking keeps CANCELLED)
        mockMvc.perform(post("/api/v1/sessions/" + timeoutSessionId + "/cancel")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(post("/api/v1/iot/devices/" + wb.uid() + "/ack")
                .header("X-Device-Uid", wb.uid())
                .header("X-Device-Key", wb.key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("command", "STOP", "sessionId", timeoutSessionId))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sessionStatus").value("CANCELLED"));
    }

    @Test
    void openApiDocumentsDeviceHeaderSecuritySchemes() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.components.securitySchemes.bearerAuth").exists())
            .andExpect(jsonPath("$.components.securitySchemes.deviceUidAuth.in").value("header"))
            .andExpect(jsonPath("$.components.securitySchemes.deviceUidAuth.name").value("X-Device-Uid"))
            .andExpect(jsonPath("$.components.securitySchemes.deviceKeyAuth.in").value("header"))
            .andExpect(jsonPath("$.components.securitySchemes.deviceKeyAuth.name").value("X-Device-Key"));
    }
}
