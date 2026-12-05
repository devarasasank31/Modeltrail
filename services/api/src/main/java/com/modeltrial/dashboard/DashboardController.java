package com.modeltrial.dashboard;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.modeltrial.api.ApiResponse;

/**
 * Dashboard statistics endpoint. Every figure is derived from persisted rows.
 */
@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/stats")
    public ResponseEntity<ApiResponse<DashboardService.DashboardStats>> stats() {
        return ResponseEntity.ok(ApiResponse.ok(dashboardService.stats()));
    }
}
