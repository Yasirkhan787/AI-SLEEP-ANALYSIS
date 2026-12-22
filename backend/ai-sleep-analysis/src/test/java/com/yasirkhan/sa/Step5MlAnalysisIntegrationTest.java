package com.yasirkhan.sa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yasirkhan.sa.entity.DisorderAlert;
import com.yasirkhan.sa.entity.EpochPrediction;
import com.yasirkhan.sa.entity.SessionEpoch;
import com.yasirkhan.sa.entity.SessionStatus;
import com.yasirkhan.sa.entity.SleepMetrics;
import com.yasirkhan.sa.entity.SleepSession;
import com.yasirkhan.sa.entity.User;
import com.yasirkhan.sa.repository.DisorderAlertRepository;
import com.yasirkhan.sa.repository.EpochPredictionRepository;
import com.yasirkhan.sa.repository.RecommendationRepository;
import com.yasirkhan.sa.repository.RefreshTokenRepository;
import com.yasirkhan.sa.repository.SessionEpochRepository;
import com.yasirkhan.sa.repository.SleepMetricsRepository;
import com.yasirkhan.sa.repository.SleepSessionRepository;
import com.yasirkhan.sa.repository.UserRepository;
import com.yasirkhan.sa.service.SessionAnalysisDispatcher;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
    "app.scheduler.watchdog-delay-ms=3600000",
    "spring.http.clients.connect-timeout=1s",
    "spring.http.clients.read-timeout=500ms"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Step5MlAnalysisIntegrationTest {

    private static final HttpServer STUB_SERVER;
    private static final ExecutorService STUB_EXECUTOR;
    private static final AtomicBoolean HEALTH_UP = new AtomicBoolean(true);
    private static final AtomicInteger PREDICT_STATUS = new AtomicInteger(200);
    private static final AtomicLong PREDICT_DELAY_MS = new AtomicLong(0);
    private static final AtomicReference<String> PREDICT_BODY = new AtomicReference<>();
    private static final AtomicInteger PREDICT_CALLS = new AtomicInteger();
    private static final List<String> CAPTURED_PREDICT_REQUESTS = new CopyOnWriteArrayList<>();
    private static final List<String> CAPTURED_PREDICT_HEADER_NAMES = new CopyOnWriteArrayList<>();

    static {
        try {
            STUB_SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            STUB_SERVER.createContext("/health", Step5MlAnalysisIntegrationTest::handleHealth);
            STUB_SERVER.createContext("/predict", Step5MlAnalysisIntegrationTest::handlePredict);
            STUB_EXECUTOR = Executors.newCachedThreadPool(runnable -> {
                Thread thread = new Thread(runnable, "ml-stub");
                thread.setDaemon(true);
                return thread;
            });
            STUB_SERVER.setExecutor(STUB_EXECUTOR);
            STUB_SERVER.start();
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void mlProperties(DynamicPropertyRegistry registry) {
        registry.add(
            "app.ml.base-url",
            () -> "http://127.0.0.1:" + STUB_SERVER.getAddress().getPort()
        );
    }

    @AfterAll
    static void stopStubServer() {
        STUB_SERVER.stop(0);
        STUB_EXECUTOR.shutdownNow();
    }

    private static void handleHealth(HttpExchange exchange) throws IOException {
        boolean up = HEALTH_UP.get();
        sendJson(exchange, up ? 200 : 503, up ? "{\"status\":\"ok\"}" : "{\"status\":\"down\"}");
    }

    private static void handlePredict(HttpExchange exchange) {
        try {
            String requestBody = new String(
                exchange.getRequestBody().readAllBytes(),
                StandardCharsets.UTF_8
            );
            CAPTURED_PREDICT_REQUESTS.add(requestBody);
            CAPTURED_PREDICT_HEADER_NAMES.add(
                String.join(",", exchange.getRequestHeaders().keySet()).toLowerCase(Locale.ROOT)
            );
            PREDICT_CALLS.incrementAndGet();
            long delay = PREDICT_DELAY_MS.get();
            if (delay > 0) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            int responseStatus = PREDICT_STATUS.get();
            if (responseStatus != 200) {
                sendJson(exchange, responseStatus, "{\"detail\":\"stub failure\"}");
                return;
            }
            String body = PREDICT_BODY.get();
            if (body == null) {
                sendJson(exchange, 500, "{\"detail\":\"missing stub response\"}");
                return;
            }
            sendJson(exchange, 200, body);
        } catch (IOException ex) {
            // Client read timeouts close the connection before the delayed write completes.
        }
    }

    private static void sendJson(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static String successBody(
        long sessionId,
        double sleepScore,
        String patternSummary,
        int... epochIndexes
    ) {
        StringBuilder predictions = new StringBuilder();
        for (int i = 0; i < epochIndexes.length; i++) {
            if (i > 0) {
                predictions.append(',');
            }
            predictions.append(String.format(
                Locale.ROOT,
                "{\"epochIndex\":%d,\"stage\":\"Light\",\"confidence\":0.9,"
                    + "\"apneaProbability\":0.25}",
                epochIndexes[i]
            ));
        }
        return String.format(
            Locale.ROOT,
            """
            {
              "sessionId": %d,
              "sleepScore": %.1f,
              "qualityLabel": "Good",
              "starRating": 4.0,
              "sleepEfficiency": 88.0,
              "timeInBedMinutes": 480.0,
              "totalSleepMinutes": 420.0,
              "awakeMinutes": 60.0,
              "sleepOnsetMinutes": 15.0,
              "awakenings": 3,
              "avgHeartRate": 199.0,
              "minHeartRate": 150.0,
              "maxHeartRate": 200.0,
              "avgSpo2": 51.0,
              "minSpo2": 50.0,
              "stageMinutes": {"Wake": 60.0, "Light": 200.0, "Deep": 100.0, "REM": 120.0},
              "stagePercentages": {"Wake": 14.3, "Light": 47.6, "Deep": 23.8, "REM": 28.6},
              "stressScore": 35.5,
              "stressLevel": "Low",
              "emotionalState": "Calm",
              "stressIsEstimated": true,
              "apneaAnalysis": {
                "riskLevel": "MODERATE",
                "estimatedAhi": 12.5,
                "apneaEvents": 5,
                "apneaEpochs": 20,
                "avgProbability": 0.42
              },
              "patternSummary": "%s",
              "disclaimer": "ML wellness disclaimer.",
              "alerts": [
                {"alertType": "SLEEP_APNEA_RISK", "riskLevel": "MODERATE",
                 "title": "Apnea risk", "message": "Elevated apnea signs."},
                {"alertType": "LOW_SPO2", "riskLevel": "HIGH",
                 "title": "Low oxygen", "message": "SpO2 dipped."}
              ],
              "recommendations": [
                {"category": "ROOM_TEMPERATURE", "title": "Cool the room",
                 "message": "Keep room cool."},
                {"category": "NOISE", "title": "Reduce noise",
                 "message": "Use white noise."}
              ],
              "epochPredictions": [%s]
            }
            """,
            sessionId,
            sleepScore,
            patternSummary,
            predictions
        );
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SessionAnalysisDispatcher analysisDispatcher;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private SleepSessionRepository sessionRepository;

    @Autowired
    private SessionEpochRepository epochRepository;

    @Autowired
    private SleepMetricsRepository metricsRepository;

    @Autowired
    private EpochPredictionRepository predictionRepository;

    @Autowired
    private DisorderAlertRepository alertRepository;

    @Autowired
    private RecommendationRepository recommendationRepository;

    private final List<Long> createdUserIds = new ArrayList<>();

    private record UserAuth(Long userId, String accessToken) {
    }

    @BeforeEach
    void resetStubAndTracking() {
        HEALTH_UP.set(true);
        PREDICT_STATUS.set(200);
        PREDICT_DELAY_MS.set(0);
        PREDICT_CALLS.set(0);
        CAPTURED_PREDICT_REQUESTS.clear();
        CAPTURED_PREDICT_HEADER_NAMES.clear();
        PREDICT_BODY.set(successBody(0L, 82.5, "Stub summary.", 0, 1, 2));
        createdUserIds.clear();
    }

    @AfterEach
    void cleanupTestRows() {
        for (Long userId : createdUserIds) {
            List<SleepSession> sessions = sessionRepository.findByUserIdOrderByStartedAtDesc(userId);
            for (SleepSession session : sessions) {
                analysisDispatcher.reset(session.getId());
                predictionRepository.deleteAll(
                    predictionRepository.findBySessionIdOrderByEpochIndexAsc(session.getId())
                );
                metricsRepository.findBySessionId(session.getId()).ifPresent(metricsRepository::delete);
                epochRepository.deleteAll(
                    epochRepository.findBySessionIdOrderByEpochIndexAsc(session.getId())
                );
            }
            alertRepository.deleteAll(alertRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId));
            recommendationRepository.deleteAll(
                recommendationRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId)
            );
            sessionRepository.deleteAll(sessions);
            refreshTokenRepository.deleteAll(
                refreshTokenRepository.findAll().stream()
                    .filter(token -> token.getUser().getId().equals(userId))
                    .toList()
            );
            userRepository.deleteById(userId);
        }
    }

    private UserAuth registerUser(String name) throws Exception {
        String email = "step5-" + UUID.randomUUID() + "@example.com";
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

    private User userEntity(Long userId) {
        return userRepository.findById(userId).orElseThrow();
    }

    private Long createSession(
        Long userId,
        SessionStatus status,
        Instant startedAt,
        Instant endedAt
    ) {
        SleepSession session = sessionRepository.saveAndFlush(SleepSession.builder()
            .user(userEntity(userId))
            .status(status)
            .startedAt(startedAt)
            .endedAt(endedAt)
            .epochCount(0)
            .createdAt(startedAt)
            .updatedAt(startedAt)
            .build());
        return session.getId();
    }

    private Long createAnalyzingSession(Long userId) {
        Instant startedAt = Instant.now().minusSeconds(3600);
        return createSession(userId, SessionStatus.ANALYZING, startedAt, startedAt.plusSeconds(2700));
    }

    private Long createCompletedSession(Long userId, Instant startedAt, double score) {
        Long sessionId = createSession(
            userId,
            SessionStatus.COMPLETED,
            startedAt,
            startedAt.plusSeconds(3600)
        );
        SleepSession session = sessionRepository.findById(sessionId).orElseThrow();
        metricsRepository.saveAndFlush(SleepMetrics.builder()
            .session(session)
            .sleepScore(score)
            .qualityLabel("Good")
            .starRating(4.0)
            .sleepEfficiency(88.0)
            .timeInBedMinutes(480.0)
            .totalSleepMinutes(420.0)
            .awakeMinutes(60.0)
            .sleepOnsetMinutes(15.0)
            .awakenings(3)
            .avgHeartRate(68.0)
            .minHeartRate(55.0)
            .maxHeartRate(85.0)
            .avgSpo2(97.0)
            .minSpo2(94.0)
            .wakeMinutes(60.0)
            .lightMinutes(200.0)
            .deepMinutes(100.0)
            .remMinutes(120.0)
            .wakePct(14.3)
            .lightPct(47.6)
            .deepPct(23.8)
            .remPct(28.6)
            .stressScore(30.0)
            .stressLevel("Low")
            .emotionalState("Calm")
            .stressIsEstimated(true)
            .spo2DataAvailable(true)
            .spo2CoveragePct(100.0)
            .apneaDataAvailable(false)
            .skinTempDataAvailable(false)
            .hubDataAvailable(false)
            .expectedEpochs(1)
            .epochsAnalyzed(1)
            .hasEpochGaps(false)
            .dataQualityWarnings(List.of())
            .patternSummary("Stored summary.")
            .disclaimer("Wellness disclaimer.")
            .build());
        return sessionId;
    }

    private void addEpoch(
        Long sessionId,
        int epochIndex,
        Double hrMean,
        Double activityMean,
        Double spo2Mean,
        Double skinTemp,
        Double roomTemp
    ) {
        SleepSession session = sessionRepository.findById(sessionId).orElseThrow();
        SessionEpoch epoch = SessionEpoch.builder()
            .session(session)
            .epochIndex(epochIndex)
            .hrMean(hrMean)
            .hrMin(hrMean == null ? null : hrMean - 5.0)
            .hrMax(hrMean == null ? null : hrMean + 5.0)
            .activityMean(activityMean)
            .spo2Mean(spo2Mean)
            .spo2Min(spo2Mean == null ? null : spo2Mean - 1.0)
            .skinTemp(skinTemp)
            .roomTemp(roomTemp)
            .wristbandReceivedAt(hrMean == null ? null : Instant.now())
            .hubReceivedAt(roomTemp == null ? null : Instant.now())
            .build();
        epochRepository.saveAndFlush(epoch);
        session.setEpochCount(session.getEpochCount() + 1);
        sessionRepository.saveAndFlush(session);
    }

    private void addFullEpoch(Long sessionId, int epochIndex, double hrMean) {
        addEpoch(sessionId, epochIndex, hrMean, 0.02 + epochIndex * 0.01, 96.0 + epochIndex, 34.0, 21.5);
    }

    private void dispatchAnalysis(Long sessionId) {
        analysisDispatcher.reset(sessionId);
        assertThat(analysisDispatcher.dispatchOnce(sessionId)).isTrue();
    }

    private void awaitStatus(Long sessionId, SessionStatus expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 8000L;
        SessionStatus lastStatus = null;
        while (System.currentTimeMillis() < deadline) {
            lastStatus = sessionRepository.findById(sessionId)
                .map(SleepSession::getStatus)
                .orElse(null);
            if (lastStatus == expected) {
                return;
            }
            Thread.sleep(50L);
        }
        assertThat(lastStatus).as("session %s status", sessionId).isEqualTo(expected);
    }

    @Test
    void healthReportsMlUpAndDegradedWhenMlIsDown() throws Exception {
        HEALTH_UP.set(true);
        mockMvc.perform(get("/api/v1/system/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"))
            .andExpect(jsonPath("$.database").value("UP"))
            .andExpect(jsonPath("$.ml").value("UP"));

        HEALTH_UP.set(false);
        mockMvc.perform(get("/api/v1/system/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("DEGRADED"))
            .andExpect(jsonPath("$.database").value("UP"))
            .andExpect(jsonPath("$.ml").value("DOWN"));
    }

    @Test
    void completedAnalysisPersistsApisAndReanalysisReplacesResults() throws Exception {
        UserAuth user = registerUser("Alice");
        Long sessionId = createAnalyzingSession(user.userId());
        addFullEpoch(sessionId, 0, 60.0);
        addFullEpoch(sessionId, 1, 70.0);
        addFullEpoch(sessionId, 2, 80.0);
        PREDICT_BODY.set(successBody(sessionId, 82.5, "ML wellness summary for session one.", 0, 1, 2));

        dispatchAnalysis(sessionId);
        awaitStatus(sessionId, SessionStatus.COMPLETED);

        assertThat(PREDICT_CALLS).hasValue(1);
        assertThat(CAPTURED_PREDICT_HEADER_NAMES.getFirst())
            .doesNotContain("upgrade")
            .doesNotContain("http2-settings");
        JsonNode predictRequest = objectMapper.readTree(CAPTURED_PREDICT_REQUESTS.getFirst());
        assertThat(predictRequest.get("sessionId").asLong()).isEqualTo(sessionId);
        assertThat(predictRequest.get("epochs").size()).isEqualTo(3);
        assertThat(predictRequest.get("epochs").get(0).get("epochIndex").asInt()).isZero();
        assertThat(predictRequest.get("epochs").get(2).get("epochIndex").asInt()).isEqualTo(2);
        assertThat(predictRequest.get("epochs").get(0).has("spo2Mean")).isTrue();
        assertThat(predictRequest.get("epochs").get(0).has("skinTemp")).isTrue();

        SleepSession storedSession = sessionRepository.findById(sessionId).orElseThrow();
        assertThat(storedSession.getStatus()).isEqualTo(SessionStatus.COMPLETED);
        assertThat(storedSession.getErrorMessage()).isNull();

        SleepMetrics metrics = metricsRepository.findBySessionId(sessionId).orElseThrow();
        assertThat(metrics.getSleepScore()).isEqualTo(82.5);
        assertThat(metrics.getQualityLabel()).isEqualTo("Good");
        assertThat(metrics.getAvgHeartRate()).isEqualTo(70.0);
        assertThat(metrics.getMinHeartRate()).isEqualTo(55.0);
        assertThat(metrics.getMaxHeartRate()).isEqualTo(85.0);
        assertThat(metrics.getAvgSpo2()).isEqualTo(97.0);
        assertThat(metrics.getMinSpo2()).isEqualTo(95.0);
        assertThat(metrics.getSpo2DataAvailable()).isTrue();
        assertThat(metrics.getSpo2CoveragePct()).isEqualTo(100.0);
        assertThat(metrics.getApneaDataAvailable()).isTrue();
        assertThat(metrics.getApneaRiskLevel()).isEqualTo("MODERATE");
        assertThat(metrics.getEstimatedAhi()).isEqualTo(12.5);
        assertThat(metrics.getApneaEvents()).isEqualTo(5);
        assertThat(metrics.getApneaEpochs()).isEqualTo(20);
        assertThat(metrics.getApneaAvgProbability()).isEqualTo(0.42);
        assertThat(metrics.getSkinTempDataAvailable()).isTrue();
        assertThat(metrics.getHubDataAvailable()).isTrue();
        assertThat(metrics.getExpectedEpochs()).isEqualTo(3);
        assertThat(metrics.getEpochsAnalyzed()).isEqualTo(3);
        assertThat(metrics.getHasEpochGaps()).isFalse();
        assertThat(metrics.getDataQualityWarnings()).isEmpty();
        assertThat(metrics.getPatternSummary()).contains("ML wellness summary for session one.");

        List<EpochPrediction> predictions =
            predictionRepository.findBySessionIdOrderByEpochIndexAsc(sessionId);
        assertThat(predictions).hasSize(3);
        assertThat(predictions).allSatisfy(prediction -> {
            assertThat(prediction.getStage()).isEqualTo("Light");
            assertThat(prediction.getConfidence()).isEqualTo(0.9);
            assertThat(prediction.getApneaProbability()).isEqualTo(0.25);
        });
        assertThat(alertRepository.findByUserIdOrderByCreatedAtDescIdDesc(user.userId()))
            .hasSize(2)
            .extracting(DisorderAlert::getAlertType)
            .containsExactlyInAnyOrder("SLEEP_APNEA_RISK", "LOW_SPO2");
        assertThat(recommendationRepository.findByUserIdAndSessionIdOrderByIdAsc(user.userId(), sessionId))
            .hasSize(2);

        mockMvc.perform(get("/api/v1/reports/sessions/" + sessionId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sessionId").value(sessionId))
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.sleepScore").value(82.5))
            .andExpect(jsonPath("$.qualityLabel").value("Good"))
            .andExpect(jsonPath("$.avgHeartRate").value(70.0))
            .andExpect(jsonPath("$.minHeartRate").value(55.0))
            .andExpect(jsonPath("$.maxHeartRate").value(85.0))
            .andExpect(jsonPath("$.avgSpo2").value(97.0))
            .andExpect(jsonPath("$.minSpo2").value(95.0))
            .andExpect(jsonPath("$.stageMinutes.Wake").value(60.0))
            .andExpect(jsonPath("$.stagePercentages.REM").value(28.6))
            .andExpect(jsonPath("$.stressScore").value(35.5))
            .andExpect(jsonPath("$.stressLevel").value("Low"))
            .andExpect(jsonPath("$.emotionalState").value("Calm"))
            .andExpect(jsonPath("$.stressIsEstimated").value(true))
            .andExpect(jsonPath("$.apneaAnalysis.riskLevel").value("MODERATE"))
            .andExpect(jsonPath("$.apneaAnalysis.estimatedAhi").value(12.5))
            .andExpect(jsonPath("$.patternSummary").value(
                org.hamcrest.Matchers.containsString("ML wellness summary for session one.")
            ))
            .andExpect(jsonPath("$.disclaimer").value("ML wellness disclaimer."))
            .andExpect(jsonPath("$.spo2DataAvailable").value(true))
            .andExpect(jsonPath("$.spo2CoveragePct").value(100.0))
            .andExpect(jsonPath("$.apneaDataAvailable").value(true))
            .andExpect(jsonPath("$.skinTempDataAvailable").value(true))
            .andExpect(jsonPath("$.hubDataAvailable").value(true))
            .andExpect(jsonPath("$.expectedEpochs").value(3))
            .andExpect(jsonPath("$.epochsAnalyzed").value(3))
            .andExpect(jsonPath("$.hasEpochGaps").value(false))
            .andExpect(jsonPath("$.dataQualityWarnings.length()").value(0));

        mockMvc.perform(get("/api/v1/reports/latest")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sessionId").value(sessionId));

        mockMvc.perform(get("/api/v1/reports/sessions/" + sessionId + "/hypnogram")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sessionId").value(sessionId))
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.epochCount").value(3))
            .andExpect(jsonPath("$.epochs[0].epochIndex").value(0))
            .andExpect(jsonPath("$.epochs[0].hrMean").value(60.0))
            .andExpect(jsonPath("$.epochs[0].roomTemp").value(21.5))
            .andExpect(jsonPath("$.epochs[0].stage").value("Light"))
            .andExpect(jsonPath("$.epochs[0].confidence").value(0.9))
            .andExpect(jsonPath("$.epochs[0].apneaProbability").value(0.25))
            .andExpect(jsonPath("$.epochs[2].epochIndex").value(2));

        MvcResult alertsResult = mockMvc.perform(get("/api/v1/alerts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andReturn();
        JsonNode alertsJson = objectMapper.readTree(alertsResult.getResponse().getContentAsString());
        long firstAlertId = alertsJson.get(0).get("id").asLong();

        mockMvc.perform(get("/api/v1/alerts?unread=true")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2));

        mockMvc.perform(patch("/api/v1/alerts/" + firstAlertId + "/read")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(firstAlertId))
            .andExpect(jsonPath("$.isRead").value(true));

        mockMvc.perform(get("/api/v1/alerts?unread=true")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1));

        mockMvc.perform(get("/api/v1/recommendations")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2));
        mockMvc.perform(get("/api/v1/recommendations")
                .param("sessionId", sessionId.toString())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].sessionId").value(sessionId))
            .andExpect(jsonPath("$[0].category").isString());

        mockMvc.perform(get("/api/v1/history/sessions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].sessionId").value(sessionId))
            .andExpect(jsonPath("$.items[0].status").value("COMPLETED"))
            .andExpect(jsonPath("$.items[0].sleepScore").value(82.5))
            .andExpect(jsonPath("$.items[0].apneaDataAvailable").value(true))
            .andExpect(jsonPath("$.page").value(0))
            .andExpect(jsonPath("$.size").value(20))
            .andExpect(jsonPath("$.totalItems").value(1))
            .andExpect(jsonPath("$.totalPages").value(1))
            .andExpect(jsonPath("$.hasNext").value(false));

        mockMvc.perform(get("/api/v1/history/summary?range=week")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.range").value("week"))
            .andExpect(jsonPath("$.sessionCount").value(1))
            .andExpect(jsonPath("$.averageSleepScore").value(82.5))
            .andExpect(jsonPath("$.averageSleepEfficiency").value(88.0))
            .andExpect(jsonPath("$.averageTotalSleepMinutes").value(420.0))
            .andExpect(jsonPath("$.averageHeartRate").value(70.0))
            .andExpect(jsonPath("$.averageSpo2").value(97.0))
            .andExpect(jsonPath("$.trend.length()").value(1))
            .andExpect(jsonPath("$.trend[0].sessionId").value(sessionId));

        PREDICT_BODY.set(successBody(sessionId, 91.0, "Reanalysis summary.", 0, 1, 2));
        mockMvc.perform(post("/api/v1/sessions/" + sessionId + "/reanalyze")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.id").value(sessionId))
            .andExpect(jsonPath("$.status").value("ANALYZING"));
        awaitStatus(sessionId, SessionStatus.COMPLETED);

        assertThat(PREDICT_CALLS).hasValue(2);
        SleepMetrics reanalyzed = metricsRepository.findBySessionId(sessionId).orElseThrow();
        assertThat(reanalyzed.getSleepScore()).isEqualTo(91.0);
        assertThat(reanalyzed.getPatternSummary()).contains("Reanalysis summary.");
        assertThat(predictionRepository.findBySessionIdOrderByEpochIndexAsc(sessionId)).hasSize(3);
        assertThat(alertRepository.findByUserIdOrderByCreatedAtDescIdDesc(user.userId())).hasSize(2);
        assertThat(recommendationRepository.findByUserIdAndSessionIdOrderByIdAsc(user.userId(), sessionId))
            .hasSize(2);
        mockMvc.perform(get("/api/v1/reports/sessions/" + sessionId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sleepScore").value(91.0));
    }

    @Test
    void allNullSpo2AndSkinTempOmitKeysSuppressApneaAndWarnTruthfully() throws Exception {
        UserAuth user = registerUser("Bob");
        Long sessionId = createAnalyzingSession(user.userId());
        addEpoch(sessionId, 0, 60.0, 0.02, null, null, null);
        addEpoch(sessionId, 1, 64.0, 0.03, null, null, null);
        PREDICT_BODY.set(successBody(sessionId, 60.0, "Stub wellness summary without diagnosis.", 0, 1));

        dispatchAnalysis(sessionId);
        awaitStatus(sessionId, SessionStatus.COMPLETED);

        JsonNode request = objectMapper.readTree(CAPTURED_PREDICT_REQUESTS.getFirst());
        JsonNode firstEpoch = request.get("epochs").get(0);
        assertThat(firstEpoch.has("spo2Mean")).isFalse();
        assertThat(firstEpoch.has("skinTemp")).isFalse();
        assertThat(firstEpoch.has("roomTemp")).isTrue();
        assertThat(firstEpoch.get("roomTemp").isNull()).isTrue();

        SleepMetrics metrics = metricsRepository.findBySessionId(sessionId).orElseThrow();
        assertThat(metrics.getAvgSpo2()).isNull();
        assertThat(metrics.getMinSpo2()).isNull();
        assertThat(metrics.getSpo2DataAvailable()).isFalse();
        assertThat(metrics.getSpo2CoveragePct()).isEqualTo(0.0);
        assertThat(metrics.getApneaDataAvailable()).isFalse();
        assertThat(metrics.getApneaRiskLevel()).isNull();
        assertThat(metrics.getEstimatedAhi()).isNull();
        assertThat(metrics.getApneaEvents()).isNull();
        assertThat(metrics.getApneaEpochs()).isNull();
        assertThat(metrics.getApneaAvgProbability()).isNull();
        assertThat(metrics.getSkinTempDataAvailable()).isFalse();
        assertThat(metrics.getHubDataAvailable()).isFalse();
        assertThat(metrics.getDataQualityWarnings()).hasSize(1);
        assertThat(metrics.getDataQualityWarnings().getFirst()).contains("SpO2 coverage was 0.0%");
        assertThat(metrics.getPatternSummary()).contains("Apnea analysis is unavailable");

        List<EpochPrediction> predictions =
            predictionRepository.findBySessionIdOrderByEpochIndexAsc(sessionId);
        assertThat(predictions).hasSize(2);
        assertThat(predictions).allSatisfy(prediction -> {
            assertThat(prediction.getStage()).isEqualTo("Light");
            assertThat(prediction.getApneaProbability()).isNull();
        });
        assertThat(alertRepository.findByUserIdOrderByCreatedAtDescIdDesc(user.userId()))
            .hasSize(1)
            .extracting(DisorderAlert::getAlertType)
            .containsExactly("LOW_SPO2");
        assertThat(recommendationRepository.findByUserIdAndSessionIdOrderByIdAsc(user.userId(), sessionId))
            .hasSize(2);

        mockMvc.perform(get("/api/v1/reports/sessions/" + sessionId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.avgSpo2").doesNotExist())
            .andExpect(jsonPath("$.apneaAnalysis").doesNotExist())
            .andExpect(jsonPath("$.apneaDataAvailable").value(false))
            .andExpect(jsonPath("$.spo2DataAvailable").value(false))
            .andExpect(jsonPath("$.spo2CoveragePct").value(0.0))
            .andExpect(jsonPath("$.skinTempDataAvailable").value(false))
            .andExpect(jsonPath("$.dataQualityWarnings.length()").value(1))
            .andExpect(jsonPath("$.dataQualityWarnings[0]").value(
                org.hamcrest.Matchers.containsString("Apnea analysis is unavailable")
            ))
            .andExpect(jsonPath("$.patternSummary").value(
                org.hamcrest.Matchers.containsString("Apnea analysis is unavailable")
            ))
            .andExpect(jsonPath("$.stageMinutes.Wake").value(60.0));
    }

    @Test
    void partialSpo2CoverageSendsExplicitNullsAndSuppressesApnea() throws Exception {
        UserAuth user = registerUser("Carol");
        Long sessionId = createAnalyzingSession(user.userId());
        addEpoch(sessionId, 0, 60.0, 0.02, 97.0, null, null);
        addEpoch(sessionId, 1, 62.0, 0.03, null, null, null);
        addEpoch(sessionId, 2, 64.0, 0.04, null, null, null);
        PREDICT_BODY.set(successBody(sessionId, 65.0, "Stub summary.", 0, 1, 2));

        dispatchAnalysis(sessionId);
        awaitStatus(sessionId, SessionStatus.COMPLETED);

        JsonNode request = objectMapper.readTree(CAPTURED_PREDICT_REQUESTS.getFirst());
        assertThat(request.get("epochs").get(0).get("spo2Mean").asDouble()).isEqualTo(97.0);
        assertThat(request.get("epochs").get(1).has("spo2Mean")).isTrue();
        assertThat(request.get("epochs").get(1).get("spo2Mean").isNull()).isTrue();
        assertThat(request.get("epochs").get(0).has("skinTemp")).isFalse();

        SleepMetrics metrics = metricsRepository.findBySessionId(sessionId).orElseThrow();
        assertThat(metrics.getAvgSpo2()).isEqualTo(97.0);
        assertThat(metrics.getMinSpo2()).isEqualTo(96.0);
        assertThat(metrics.getSpo2DataAvailable()).isTrue();
        assertThat(metrics.getSpo2CoveragePct()).isEqualTo(33.33);
        assertThat(metrics.getApneaDataAvailable()).isFalse();
        assertThat(metrics.getApneaRiskLevel()).isNull();
        assertThat(metrics.getApneaAvgProbability()).isNull();
        assertThat(metrics.getDataQualityWarnings()).hasSize(1);
        assertThat(metrics.getDataQualityWarnings().getFirst()).contains("33.3%");

        List<EpochPrediction> predictions =
            predictionRepository.findBySessionIdOrderByEpochIndexAsc(sessionId);
        assertThat(predictions).allSatisfy(
            prediction -> assertThat(prediction.getApneaProbability()).isNull()
        );
        assertThat(alertRepository.findByUserIdOrderByCreatedAtDescIdDesc(user.userId()))
            .hasSize(1)
            .extracting(DisorderAlert::getAlertType)
            .containsExactly("LOW_SPO2");

        mockMvc.perform(get("/api/v1/reports/sessions/" + sessionId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.avgSpo2").value(97.0))
            .andExpect(jsonPath("$.apneaAnalysis").doesNotExist())
            .andExpect(jsonPath("$.apneaDataAvailable").value(false))
            .andExpect(jsonPath("$.spo2DataAvailable").value(true))
            .andExpect(jsonPath("$.spo2CoveragePct").value(33.33))
            .andExpect(jsonPath("$.dataQualityWarnings[0]").value(
                org.hamcrest.Matchers.containsString("<50%")
            ));
    }

    @Test
    void epochGapsComputeExpectedSpanWarnAndOmitApneaFromReportApi() throws Exception {
        UserAuth user = registerUser("Dana");
        Long sessionId = createAnalyzingSession(user.userId());
        addEpoch(sessionId, 0, 60.0, 0.02, 96.0, null, 21.0);
        addEpoch(sessionId, 2, 64.0, 0.03, 97.0, null, null);
        addEpoch(sessionId, 4, 68.0, 0.04, 98.0, null, null);
        PREDICT_BODY.set(successBody(sessionId, 78.0, "Wellness summary with no breathing diagnosis.", 0, 2, 4));

        dispatchAnalysis(sessionId);
        awaitStatus(sessionId, SessionStatus.COMPLETED);

        SleepMetrics metrics = metricsRepository.findBySessionId(sessionId).orElseThrow();
        assertThat(metrics.getExpectedEpochs()).isEqualTo(5);
        assertThat(metrics.getEpochsAnalyzed()).isEqualTo(3);
        assertThat(metrics.getHasEpochGaps()).isTrue();
        assertThat(metrics.getSpo2CoveragePct()).isEqualTo(100.0);
        assertThat(metrics.getApneaDataAvailable()).isTrue();
        assertThat(metrics.getApneaRiskLevel()).isEqualTo("MODERATE");
        assertThat(metrics.getDataQualityWarnings()).hasSize(1);
        assertThat(metrics.getDataQualityWarnings().getFirst()).contains("Epoch gaps detected");
        assertThat(metrics.getPatternSummary()).contains("Epoch gaps detected");
        assertThat(metrics.getPatternSummary()).contains("Results may be inaccurate");
        assertThat(alertRepository.findByUserIdOrderByCreatedAtDescIdDesc(user.userId()))
            .hasSize(2)
            .extracting(DisorderAlert::getAlertType)
            .containsExactlyInAnyOrder("SLEEP_APNEA_RISK", "LOW_SPO2");

        mockMvc.perform(get("/api/v1/reports/sessions/" + sessionId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.expectedEpochs").value(5))
            .andExpect(jsonPath("$.epochsAnalyzed").value(3))
            .andExpect(jsonPath("$.hasEpochGaps").value(true))
            .andExpect(jsonPath("$.apneaDataAvailable").value(true))
            .andExpect(jsonPath("$.apneaAnalysis").doesNotExist())
            .andExpect(jsonPath("$.dataQualityWarnings.length()").value(1))
            .andExpect(jsonPath("$.dataQualityWarnings[0]").value(
                org.hamcrest.Matchers.containsString("Epoch gaps detected")
            ))
            .andExpect(jsonPath("$.patternSummary").value(
                org.hamcrest.Matchers.containsString("Results may be inaccurate")
            ));

        mockMvc.perform(get("/api/v1/reports/sessions/" + sessionId + "/hypnogram")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.epochCount").value(3))
            .andExpect(jsonPath("$.epochs[1].epochIndex").value(2))
            .andExpect(jsonPath("$.epochs[1].stage").value("Light"));
    }

    @Test
    void insufficientEligibleEpochsSkipsMlAndStoresMetadataOnlyReport() throws Exception {
        UserAuth user = registerUser("Eve");
        Long sessionId = createAnalyzingSession(user.userId());
        addEpoch(sessionId, 0, 60.0, 0.02, 96.0, null, null);
        addEpoch(sessionId, 1, null, 0.03, 97.0, null, null);

        dispatchAnalysis(sessionId);
        awaitStatus(sessionId, SessionStatus.INSUFFICIENT_DATA);

        assertThat(PREDICT_CALLS).hasValue(0);
        assertThat(predictionRepository.findBySessionIdOrderByEpochIndexAsc(sessionId)).isEmpty();
        assertThat(alertRepository.findByUserIdOrderByCreatedAtDescIdDesc(user.userId())).isEmpty();
        assertThat(recommendationRepository.findByUserIdAndSessionIdOrderByIdAsc(user.userId(), sessionId))
            .isEmpty();

        SleepMetrics metrics = metricsRepository.findBySessionId(sessionId).orElseThrow();
        assertThat(metrics.getSleepScore()).isNull();
        assertThat(metrics.getQualityLabel()).isNull();
        assertThat(metrics.getAvgHeartRate()).isNull();
        assertThat(metrics.getAvgSpo2()).isNull();
        assertThat(metrics.getEpochsAnalyzed()).isEqualTo(1);
        assertThat(metrics.getExpectedEpochs()).isEqualTo(1);
        assertThat(metrics.getHasEpochGaps()).isFalse();
        assertThat(metrics.getApneaDataAvailable()).isFalse();
        assertThat(metrics.getDataQualityWarnings()).hasSize(1);
        assertThat(metrics.getPatternSummary()).contains("No ML analysis was performed");
        assertThat(sessionRepository.findById(sessionId).orElseThrow().getErrorMessage())
            .contains("Insufficient usable epochs");

        mockMvc.perform(get("/api/v1/reports/sessions/" + sessionId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("INSUFFICIENT_DATA"))
            .andExpect(jsonPath("$.sleepScore").doesNotExist())
            .andExpect(jsonPath("$.apneaAnalysis").doesNotExist())
            .andExpect(jsonPath("$.epochsAnalyzed").value(1))
            .andExpect(jsonPath("$.expectedEpochs").value(1))
            .andExpect(jsonPath("$.avgHeartRate").doesNotExist())
            .andExpect(jsonPath("$.dataQualityWarnings.length()").value(1));

        mockMvc.perform(get("/api/v1/history/sessions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].sessionId").value(sessionId))
            .andExpect(jsonPath("$.items[0].status").value("INSUFFICIENT_DATA"))
            .andExpect(jsonPath("$.items[0].sleepScore").doesNotExist());
    }

    @Test
    void mlFailureAndTimeoutRetryThroughReanalyze() throws Exception {
        UserAuth user = registerUser("Frank");
        Long sessionId = createAnalyzingSession(user.userId());
        addEpoch(sessionId, 0, 60.0, 0.02, 96.0, null, null);
        addEpoch(sessionId, 1, 64.0, 0.03, 97.0, null, null);
        PREDICT_STATUS.set(500);

        dispatchAnalysis(sessionId);
        awaitStatus(sessionId, SessionStatus.ANALYSIS_FAILED);

        SleepSession failed = sessionRepository.findById(sessionId).orElseThrow();
        assertThat(failed.getErrorMessage()).contains("HTTP 500");
        assertThat(metricsRepository.findBySessionId(sessionId)).isEmpty();
        assertThat(predictionRepository.findBySessionIdOrderByEpochIndexAsc(sessionId)).isEmpty();
        assertThat(alertRepository.findByUserIdOrderByCreatedAtDescIdDesc(user.userId())).isEmpty();
        assertThat(recommendationRepository.findByUserIdAndSessionIdOrderByIdAsc(user.userId(), sessionId))
            .isEmpty();

        mockMvc.perform(get("/api/v1/reports/sessions/" + sessionId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mockMvc.perform(get("/api/v1/reports/latest")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mockMvc.perform(get("/api/v1/history/sessions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].status").value("ANALYSIS_FAILED"))
            .andExpect(jsonPath("$.items[0].errorMessage").isString());

        PREDICT_STATUS.set(200);
        PREDICT_DELAY_MS.set(900);
        PREDICT_BODY.set(successBody(sessionId, 77.0, "Recovered summary.", 0, 1));
        mockMvc.perform(post("/api/v1/sessions/" + sessionId + "/reanalyze")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("ANALYZING"));
        awaitStatus(sessionId, SessionStatus.ANALYSIS_FAILED);
        assertThat(sessionRepository.findById(sessionId).orElseThrow().getErrorMessage())
            .contains("timed out");

        PREDICT_DELAY_MS.set(0);
        mockMvc.perform(post("/api/v1/sessions/" + sessionId + "/reanalyze")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("ANALYZING"));
        awaitStatus(sessionId, SessionStatus.COMPLETED);

        SleepSession completed = sessionRepository.findById(sessionId).orElseThrow();
        assertThat(completed.getErrorMessage()).isNull();
        assertThat(metricsRepository.findBySessionId(sessionId).orElseThrow().getSleepScore())
            .isEqualTo(77.0);
        assertThat(predictionRepository.findBySessionIdOrderByEpochIndexAsc(sessionId)).hasSize(2);
        assertThat(alertRepository.findByUserIdOrderByCreatedAtDescIdDesc(user.userId())).hasSize(2);
        assertThat(recommendationRepository.findByUserIdAndSessionIdOrderByIdAsc(user.userId(), sessionId))
            .hasSize(2);
        mockMvc.perform(get("/api/v1/reports/sessions/" + sessionId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sleepScore").value(77.0))
            .andExpect(jsonPath("$.apneaAnalysis.riskLevel").value("MODERATE"));
    }

    @Test
    void ownershipQueryValidationAndReanalyzeStateRules() throws Exception {
        UserAuth alice = registerUser("Alice Owner");
        UserAuth bob = registerUser("Bob Other");
        Instant now = Instant.now();
        Long aliceSession = createCompletedSession(alice.userId(), now.minusSeconds(7200), 80.0);
        Long bobSession = createCompletedSession(bob.userId(), now.minusSeconds(10800), 70.0);
        DisorderAlert bobAlert = alertRepository.saveAndFlush(DisorderAlert.builder()
            .user(userEntity(bob.userId()))
            .session(sessionRepository.findById(bobSession).orElseThrow())
            .alertType("LOW_SPO2")
            .riskLevel("HIGH")
            .title("Bob alert")
            .message("Bob only.")
            .read(false)
            .build());

        mockMvc.perform(get("/api/v1/reports/sessions/" + bobSession)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mockMvc.perform(get("/api/v1/reports/sessions/" + bobSession + "/hypnogram")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/reports/latest")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sessionId").value(aliceSession));
        mockMvc.perform(get("/api/v1/reports/sessions/" + bobSession + "/hypnogram")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.epochCount").value(0));
        mockMvc.perform(patch("/api/v1/alerts/" + bobAlert.getId() + "/read")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mockMvc.perform(get("/api/v1/recommendations")
                .param("sessionId", bobSession.toString())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/sessions/" + bobSession + "/reanalyze")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/history/sessions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].sessionId").value(aliceSession));
        mockMvc.perform(get("/api/v1/history/sessions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].sessionId").value(bobSession));

        mockMvc.perform(get("/api/v1/history/sessions?page=-1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mockMvc.perform(get("/api/v1/history/sessions?size=0")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/history/sessions?size=101")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/history/summary")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mockMvc.perform(get("/api/v1/history/summary?range=year")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/history/summary?range=month")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.range").value("month"))
            .andExpect(jsonPath("$.sessionCount").value(1))
            .andExpect(jsonPath("$.averageSleepScore").value(80.0));

        mockMvc.perform(get("/api/v1/reports/latest")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sessionId").value(bobSession));

        for (SessionStatus status : List.of(
            SessionStatus.CREATED,
            SessionStatus.MONITORING,
            SessionStatus.INTERRUPTED,
            SessionStatus.ANALYZING,
            SessionStatus.CANCELLED
        )) {
            Long blockedSession = createSession(
                alice.userId(),
                status,
                now.minusSeconds(600),
                now.minusSeconds(300)
            );
            mockMvc.perform(post("/api/v1/sessions/" + blockedSession + "/reanalyze")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }
    }

    @Test
    void openApiDocumentsActiveSession204AndReanalyze202() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
            .andExpect(status().isOk())
            .andExpect(jsonPath(
                "$['paths']['/api/v1/sessions/active']['get']['responses']['204']"
            ).exists())
            .andExpect(jsonPath(
                "$['paths']['/api/v1/sessions/{id}/reanalyze']['post']['responses']['202']"
            ).exists());
    }
}
