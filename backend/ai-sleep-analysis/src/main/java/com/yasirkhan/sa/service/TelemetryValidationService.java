package com.yasirkhan.sa.service;

import com.yasirkhan.sa.entity.DeviceType;
import com.yasirkhan.sa.exception.BadRequestException;
import com.yasirkhan.sa.exception.ForbiddenException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
public class TelemetryValidationService {

    public static final Set<String> WRISTBAND_FIELDS = Set.of(
        "hrMean", "hrMin", "hrMax", "hrStd",
        "spo2Mean", "spo2Min", "spo2Max", "spo2Std",
        "activityMean", "activityStd", "activityMax",
        "skinTemp", "skinTempStd"
    );

    public static final Set<String> HUB_FIELDS = Set.of(
        "roomTemp", "humidity", "noiseDb", "snoreCount", "lightLux"
    );

    public record InvalidField(String field, String reason) {
    }

    public record ValidatedWristbandEpoch(
        Long sessionId,
        int epochIndex,
        Double hrMean,
        Double hrMin,
        Double hrMax,
        Double hrStd,
        Double spo2Mean,
        Double spo2Min,
        Double spo2Max,
        Double spo2Std,
        Double activityMean,
        Double activityStd,
        Double activityMax,
        Double skinTemp,
        Double skinTempStd,
        Map<String, Object> rawJson,
        List<InvalidField> invalidFields
    ) {
    }

    public record ValidatedHubEpoch(
        Long sessionId,
        int epochIndex,
        Double roomTemp,
        Double humidity,
        Double noiseDb,
        Integer snoreCount,
        Double lightLux,
        Map<String, Object> rawJson,
        List<InvalidField> invalidFields
    ) {
    }

    public ValidatedWristbandEpoch validateWristbandEpoch(JsonNode node, DeviceType callerType) {
        if (callerType != DeviceType.WRISTBAND) {
            throw new ForbiddenException("Only WRISTBAND devices may submit wristband telemetry.");
        }
        requireObject(node, "Wristband telemetry payload must be a JSON object.");
        rejectCrossTypeFields(node, HUB_FIELDS, "WRISTBAND", "hub");

        long sessionId = requireSessionId(node);
        int epochIndex = requireEpochIndex(node);
        List<InvalidField> invalid = new ArrayList<>();

        Double hrMean = checkRange(node, "hrMean", 30.0, 200.0, invalid);
        Double hrMin = checkRange(node, "hrMin", 30.0, 200.0, invalid);
        Double hrMax = checkRange(node, "hrMax", 30.0, 200.0, invalid);
        Double hrStd = checkNonNegative(node, "hrStd", invalid);

        Double spo2Mean = checkRange(node, "spo2Mean", 50.0, 100.0, invalid);
        Double spo2Min = checkRange(node, "spo2Min", 50.0, 100.0, invalid);
        Double spo2Max = checkRange(node, "spo2Max", 50.0, 100.0, invalid);
        Double spo2Std = checkNonNegative(node, "spo2Std", invalid);

        Double activityMean = checkNonNegative(node, "activityMean", invalid);
        Double activityStd = checkNonNegative(node, "activityStd", invalid);
        Double activityMax = checkNonNegative(node, "activityMax", invalid);

        Double skinTemp = checkRange(node, "skinTemp", 20.0, 42.0, invalid);
        Double skinTempStd = checkNonNegative(node, "skinTempStd", invalid);

        return new ValidatedWristbandEpoch(
            sessionId, epochIndex,
            hrMean, hrMin, hrMax, hrStd,
            spo2Mean, spo2Min, spo2Max, spo2Std,
            activityMean, activityStd, activityMax,
            skinTemp, skinTempStd,
            toRawMap(node),
            invalid
        );
    }

    public ValidatedHubEpoch validateHubEpoch(JsonNode node, DeviceType callerType) {
        if (callerType != DeviceType.BEDSIDE_HUB) {
            throw new ForbiddenException("Only BEDSIDE_HUB devices may submit hub telemetry.");
        }
        requireObject(node, "Hub telemetry payload must be a JSON object.");
        rejectCrossTypeFields(node, WRISTBAND_FIELDS, "BEDSIDE_HUB", "wristband");

        long sessionId = requireSessionId(node);
        int epochIndex = requireEpochIndex(node);
        List<InvalidField> invalid = new ArrayList<>();

        Double roomTemp = checkFiniteDouble(node, "roomTemp", invalid);
        Double humidity = checkRange(node, "humidity", 0.0, 100.0, invalid);
        Double noiseDb = checkFiniteDouble(node, "noiseDb", invalid);
        Integer snoreCount = checkNonNegativeInt(node, "snoreCount", invalid);
        Double lightLux = checkFiniteDouble(node, "lightLux", invalid);

        return new ValidatedHubEpoch(
            sessionId, epochIndex,
            roomTemp, humidity, noiseDb, snoreCount, lightLux,
            toRawMap(node),
            invalid
        );
    }

    private void requireObject(JsonNode node, String message) {
        if (node == null || !node.isObject()) {
            throw new BadRequestException(message);
        }
    }

    private void rejectCrossTypeFields(
        JsonNode node,
        Set<String> forbiddenFields,
        String deviceTypeLabel,
        String otherUnitLabel
    ) {
        for (String name : node.propertyNames()) {
            if (forbiddenFields.contains(name)) {
                throw new ForbiddenException(
                    deviceTypeLabel + " device cannot write " + otherUnitLabel + " sensor field '" + name + "'."
                );
            }
        }
    }

    private long requireSessionId(JsonNode node) {
        JsonNode value = node.get("sessionId");
        if (value == null || value.isNull() || !value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new BadRequestException("sessionId is required and must be a positive integer.");
        }
        long id = value.asLong();
        if (id <= 0) {
            throw new BadRequestException("sessionId must be a positive integer.");
        }
        return id;
    }

    private int requireEpochIndex(JsonNode node) {
        JsonNode value = node.get("epochIndex");
        if (value == null || value.isNull() || !value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new BadRequestException("epochIndex is required and must be an integer >= 0.");
        }
        int epochIndex = value.asInt();
        if (epochIndex < 0) {
            throw new BadRequestException("epochIndex must be >= 0.");
        }
        return epochIndex;
    }

    private Double checkRange(
        JsonNode node,
        String field,
        double min,
        double max,
        List<InvalidField> invalid
    ) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isNumber()) {
            invalid.add(new InvalidField(field, field + " must be a number in [" + min + ", " + max + "]"));
            return null;
        }
        double d = value.asDouble();
        if (!Double.isFinite(d) || d < min || d > max) {
            invalid.add(new InvalidField(field, field + " out of range [" + min + ", " + max + "]: " + value));
            return null;
        }
        return d;
    }

    private Double checkNonNegative(JsonNode node, String field, List<InvalidField> invalid) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isNumber()) {
            invalid.add(new InvalidField(field, field + " must be a number >= 0"));
            return null;
        }
        double d = value.asDouble();
        if (!Double.isFinite(d) || d < 0.0) {
            invalid.add(new InvalidField(field, field + " must be >= 0: " + value));
            return null;
        }
        return d;
    }

    private Double checkFiniteDouble(JsonNode node, String field, List<InvalidField> invalid) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isNumber()) {
            invalid.add(new InvalidField(field, field + " must be a number"));
            return null;
        }
        double d = value.asDouble();
        if (!Double.isFinite(d)) {
            invalid.add(new InvalidField(field, field + " must be finite: " + value));
            return null;
        }
        return d;
    }

    private Integer checkNonNegativeInt(JsonNode node, String field, List<InvalidField> invalid) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            invalid.add(new InvalidField(field, field + " must be an integer >= 0: " + value));
            return null;
        }
        int i = value.asInt();
        if (i < 0) {
            invalid.add(new InvalidField(field, field + " must be >= 0: " + i));
            return null;
        }
        return i;
    }

    private Map<String, Object> toRawMap(JsonNode objectNode) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : objectNode.properties()) {
            map.put(entry.getKey(), toJavaValue(entry.getValue()));
        }
        return map;
    }

    private Object toJavaValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isIntegralNumber()) {
            return node.canConvertToInt() ? node.asInt() : node.asLong();
        }
        if (node.isNumber()) {
            return node.asDouble();
        }
        if (node.isString()) {
            return node.asString();
        }
        if (node.isObject()) {
            return toRawMap(node);
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonNode child : node) {
                list.add(toJavaValue(child));
            }
            return list;
        }
        return node.toString();
    }
}
