package com.yasirkhan.sa.service;

import com.yasirkhan.sa.dto.AlertResponse;
import com.yasirkhan.sa.entity.DisorderAlert;
import com.yasirkhan.sa.exception.ResourceNotFoundException;
import com.yasirkhan.sa.repository.DisorderAlertRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AlertService {

    private final DisorderAlertRepository alertRepository;

    public AlertService(DisorderAlertRepository alertRepository) {
        this.alertRepository = alertRepository;
    }

    @Transactional(readOnly = true)
    public List<AlertResponse> listAlerts(Long userId, Boolean unread) {
        List<DisorderAlert> alerts = Boolean.TRUE.equals(unread)
            ? alertRepository.findByUserIdAndReadFalseOrderByCreatedAtDescIdDesc(userId)
            : alertRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId);
        return alerts.stream().map(this::toResponse).toList();
    }

    @Transactional
    public AlertResponse markRead(Long userId, Long alertId) {
        DisorderAlert alert = alertRepository.findByIdAndUserId(alertId, userId)
            .orElseThrow(() -> new ResourceNotFoundException("Alert not found."));
        if (!Boolean.TRUE.equals(alert.getRead())) {
            alert.setRead(Boolean.TRUE);
            alert = alertRepository.saveAndFlush(alert);
        }
        return toResponse(alert);
    }

    private AlertResponse toResponse(DisorderAlert alert) {
        return new AlertResponse(
            alert.getId(),
            alert.getSession().getId(),
            alert.getAlertType(),
            alert.getRiskLevel(),
            alert.getTitle(),
            alert.getMessage(),
            alert.getRead(),
            alert.getCreatedAt()
        );
    }
}
