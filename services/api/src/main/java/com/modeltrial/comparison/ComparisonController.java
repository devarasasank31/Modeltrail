package com.modeltrial.comparison;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.modeltrial.api.ApiResponse;

/**
 * Side-by-side comparison endpoint.
 */
@RestController
@RequestMapping("/api/experiments/{experimentId}/comparison")
public class ComparisonController {

    private final ComparisonService comparisonService;

    public ComparisonController(ComparisonService comparisonService) {
        this.comparisonService = comparisonService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<ComparisonService.ComparisonResult>> compare(
            @PathVariable Long experimentId,
            @RequestParam(required = false) List<Long> run) {

        ComparisonService.ComparisonResult result =
                comparisonService.compare(experimentId, run);
        return ResponseEntity.ok(ApiResponse.ok(result));
    }
}
