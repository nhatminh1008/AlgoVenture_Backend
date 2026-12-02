package edu.algoventure.controller;

import edu.algoventure.service.AdminInteractionLog;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/interaction-logs")
@RequiredArgsConstructor
public class AdminInteractionLogController {

    private final AdminInteractionLog logs;

    @GetMapping
    public ResponseEntity<AdminInteractionLog.Page> list(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(required = false) @Pattern(regexp = "[0-9a-f]{64}") String playerCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(logs.page(page, playerCode, fromDate, toDate));
    }
}
