package edu.algoventure.exception;

import edu.algoventure.dto.response.MaintenanceState;
import lombok.Getter;

@Getter
public class MaintenanceException extends RuntimeException {
    private final MaintenanceState maintenance;

    public MaintenanceException(MaintenanceState maintenance) {
        super("AlgoVenture đang bảo trì. " + maintenance.reason());
        this.maintenance = maintenance;
    }
}
