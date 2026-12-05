package com.modeltrial.report;

import java.nio.charset.StandardCharsets;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.modeltrial.api.ApiResponse;

/**
 * Report endpoints: JSON, Markdown download and the printable view's data source.
 */
@RestController
@RequestMapping("/api/experiments/{experimentId}/report")
public class ReportController {

    private final ReportService reportService;
    private final ObjectMapper objectMapper;

    public ReportController(ReportService reportService, ObjectMapper objectMapper) {
        this.reportService = reportService;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<ReportService.Report>> json(
            @PathVariable Long experimentId) {
        return ResponseEntity.ok(ApiResponse.ok(reportService.build(experimentId)));
    }

    /**
     * Markdown download. Served as a file so browsers save it rather than
     * rendering it inline, and the filename carries the experiment name sanitised
     * to a safe subset.
     */
    @GetMapping("/markdown")
    public ResponseEntity<byte[]> markdown(@PathVariable Long experimentId) {
        ReportService.Report report = reportService.build(experimentId);
        String markdown = reportService.toMarkdown(report);

        String safeName = report.experiment().name().replaceAll("[^A-Za-z0-9._-]+", "-");
        if (safeName.isBlank()) {
            safeName = "experiment-" + experimentId;
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "markdown", StandardCharsets.UTF_8));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(safeName + "-report.md", StandardCharsets.UTF_8)
                .build());
        return ResponseEntity.ok().headers(headers)
                .body(markdown.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * JSON download with the same sanitised filename, so exports can be saved
     * directly from a browser without going through the API viewer.
     */
    @GetMapping("/json")
    public ResponseEntity<byte[]> jsonDownload(@PathVariable Long experimentId)
            throws Exception {
        ReportService.Report report = reportService.build(experimentId);

        String safeName = report.experiment().name().replaceAll("[^A-Za-z0-9._-]+", "-");
        if (safeName.isBlank()) {
            safeName = "experiment-" + experimentId;
        }

        byte[] body = objectMapper.writerWithDefaultPrettyPrinter()
                .writeValueAsBytes(report);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(safeName + "-report.json", StandardCharsets.UTF_8)
                .build());
        return ResponseEntity.ok().headers(headers).body(body);
    }
}
