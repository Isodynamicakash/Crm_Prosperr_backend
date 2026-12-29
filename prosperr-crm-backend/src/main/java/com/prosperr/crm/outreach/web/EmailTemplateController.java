package com.prosperr.crm.outreach.web;

import com.prosperr.crm.outreach.application.EmailLogService;
import com.prosperr.crm.outreach.application.TemplateService;
import com.prosperr.crm.shared.security.CurrentUser;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Email templates for the stakeholder panel (admin's + the BDR's own), filling a template for one stakeholder,
 * and the "Log this mail" log.
 */
@RestController
public class EmailTemplateController {
    private final TemplateService templates;
    private final EmailLogService logs;
    private final CurrentUser current;

    public EmailTemplateController(TemplateService templates, EmailLogService logs, CurrentUser current) {
        this.templates = templates; this.logs = logs; this.current = current;
    }

    // ------------------------------------------------------------------ templates

    /** Admin templates + my own, for the email picker. */
    @GetMapping("/api/email-templates")
    public List<Map<String, Object>> available() { return templates.available(current.get()); }

    /** BDR: creates a personal template. Admin / manager: a company template unless {@code shared = false}. */
    @PostMapping("/api/email-templates")
    public Map<String, Object> create(@RequestBody TemplateService.NewTemplate t) { return templates.create(t, current.get()); }

    @PutMapping("/api/email-templates/{id}")
    public Map<String, Object> update(@PathVariable UUID id, @RequestBody TemplateService.TemplateUpdate u) {
        return templates.update(id, u, current.get());
    }

    @DeleteMapping("/api/email-templates/{id}")
    public void delete(@PathVariable UUID id) { templates.delete(id, current.get()); }

    /** The template filled in for this stakeholder (name, company, sender…), ready to send. */
    @GetMapping("/api/stakeholders/{id}/email-templates/{templateId}/render")
    public EmailLogService.Rendered render(@PathVariable UUID id, @PathVariable UUID templateId) {
        return logs.render(id, templateId, current.get());
    }

    // ------------------------------------------------------------------ log this mail

    @PostMapping("/api/email-logs")
    public Map<String, Object> log(@RequestBody EmailLogService.LogMail m) { return logs.log(m, current.get()); }

    @GetMapping("/api/email-logs")
    public List<Map<String, Object>> list(@RequestParam(required = false) UUID accountId,
                                          @RequestParam(required = false) UUID stakeholderId,
                                          @RequestParam(required = false) UUID ownerId,
                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                          @RequestParam(required = false) String q) {
        return logs.list(accountId, stakeholderId, ownerId, from, to, q, current.get());
    }

    /** Every call logged on stakeholders (own calls for BDR/AE, everyone's for managers and admins). */
    @GetMapping("/api/call-logs")
    public List<Map<String, Object>> calls(@RequestParam(required = false) UUID accountId,
                                           @RequestParam(required = false) UUID stakeholderId,
                                           @RequestParam(required = false) UUID ownerId,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                           @RequestParam(required = false) String q) {
        return logs.callLogs(accountId, stakeholderId, ownerId, from, to, q, current.get());
    }

    @DeleteMapping("/api/email-logs/{id}")
    public void deleteLog(@PathVariable UUID id) { logs.delete(id, current.get()); }
}
