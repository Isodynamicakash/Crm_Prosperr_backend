package com.prosperr.crm.reporting.web;

import com.prosperr.crm.reporting.application.MetricsService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.YearMonth;
import java.util.Map;

@RestController
@RequestMapping("/api/metrics")
public class MetricsController {
    private final MetricsService metrics;

    public MetricsController(MetricsService metrics) { this.metrics = metrics; }

    /** AE and BDR metrics for one month, e.g. ?month=2026-11. Defaults to the current month. */
    @GetMapping
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public Map<String, Object> month(@RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return metrics.month(month);
    }
}