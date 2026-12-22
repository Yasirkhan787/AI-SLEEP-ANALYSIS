package com.yasirkhan.sa.client;

import com.yasirkhan.sa.dto.ml.MlHealthResponse;
import com.yasirkhan.sa.dto.ml.MlPredictRequest;
import com.yasirkhan.sa.dto.ml.MlPredictResponse;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class MlServiceClient {

    private static final Logger log = LoggerFactory.getLogger(MlServiceClient.class);
    private static final Duration HEALTH_TIMEOUT = Duration.ofSeconds(2);

    private final RestClient predictClient;
    private final RestClient healthClient;

    public MlServiceClient(
        RestClient.Builder restClientBuilder,
        @Value("${app.ml.base-url}") String baseUrl,
        @Value("${spring.http.clients.connect-timeout:5s}") Duration connectTimeout,
        @Value("${spring.http.clients.read-timeout:60s}") Duration readTimeout
    ) {
        String normalizedBaseUrl = normalizeBaseUrl(baseUrl);
        this.predictClient = restClientBuilder.clone()
            .baseUrl(normalizedBaseUrl)
            .requestFactory(requestFactory(connectTimeout, readTimeout))
            .build();

        this.healthClient = restClientBuilder.clone()
            .baseUrl(normalizedBaseUrl)
            .requestFactory(requestFactory(HEALTH_TIMEOUT, HEALTH_TIMEOUT))
            .build();
    }

    public MlHealthResponse health() {
        try {
            MlHealthResponse response = healthClient.get()
                .uri("/health")
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(MlHealthResponse.class);
            if (response == null) {
                throw new MlServiceException("ML health check returned an empty response.");
            }
            return response;
        } catch (RestClientException ex) {
            throw new MlServiceException(describeFailure(ex), ex);
        }
    }

    public boolean isHealthy() {
        try {
            MlHealthResponse response = health();
            return response.status() != null && "ok".equalsIgnoreCase(response.status());
        } catch (RuntimeException ex) {
            log.debug("ML health check failed: {}", ex.getMessage());
            return false;
        }
    }

    public MlPredictResponse predict(MlPredictRequest request) {
        try {
            MlPredictResponse response = predictClient.post()
                .uri("/predict")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(MlPredictResponse.class);
            if (response == null) {
                throw new MlServiceException("ML service returned an empty analysis response.");
            }
            return response;
        } catch (RestClientResponseException ex) {
            throw new MlServiceException(
                "ML service returned HTTP " + ex.getStatusCode().value() + ".",
                ex
            );
        } catch (RestClientException ex) {
            throw new MlServiceException(describeFailure(ex), ex);
        }
    }

    private SimpleClientHttpRequestFactory requestFactory(
        Duration connectTimeout,
        Duration readTimeout
    ) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        return factory;
    }

    private String describeFailure(RestClientException ex) {
        if (ex instanceof RestClientResponseException responseException) {
            return "ML service returned HTTP " + responseException.getStatusCode().value() + ".";
        }
        if (isTimeout(ex)) {
            return "ML service request timed out.";
        }
        if (ex instanceof ResourceAccessException) {
            return "ML service is unreachable.";
        }
        return "ML service request failed.";
    }

    private boolean isTimeout(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            if (current instanceof SocketTimeoutException || current instanceof HttpTimeoutException) {
                return true;
            }
            if (current.getMessage() != null
                && current.getMessage().toLowerCase(Locale.ROOT).contains("timed out")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("app.ml.base-url must be configured.");
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
