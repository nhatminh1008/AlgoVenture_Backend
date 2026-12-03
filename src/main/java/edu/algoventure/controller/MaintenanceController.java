package edu.algoventure.controller;

import edu.algoventure.dto.response.MaintenanceState;
import edu.algoventure.service.MaintenanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class MaintenanceController {
    private final MaintenanceService maintenance;

    @GetMapping("/api/maintenance")
    public ResponseEntity<MaintenanceState> status() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(maintenance.current());
    }
}
