package edu.algoventure.service;

import edu.algoventure.dto.response.MaintenanceState;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.SystemSetting;
import edu.algoventure.repository.SystemSettingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MaintenanceService {
    private final SystemSettingRepository settings;

    // Availability must reflect PostgreSQL immediately, regardless of shared cache TTL.
    @Transactional(readOnly = true)
    public MaintenanceState current() {
        return describe(settings.findById(1).orElseThrow(ResourceNotFoundException::new));
    }

    public static MaintenanceState describe(SystemSetting setting) {
        String reason = setting.getMaintenanceReason();
        if (setting.isMaintenance() && (reason == null || reason.isBlank())) {
            reason = "Hệ thống đang bảo trì. Vui lòng thử lại sau.";
        }
        return new MaintenanceState(setting.isMaintenance(), reason, setting.getMaintenanceStartedAt(),
                setting.getMaintenanceEstimatedEndAt(), setting.getMaintenanceUpdatedAt());
    }
}
