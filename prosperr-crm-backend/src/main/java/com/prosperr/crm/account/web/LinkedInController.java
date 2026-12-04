package com.prosperr.crm.account.web;

import com.prosperr.crm.account.application.LinkedInPreviewService;
import com.prosperr.crm.account.application.LinkedInService;
import com.prosperr.crm.shared.security.CurrentUser;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/** LinkedIn details read from pages the BDR saved and uploaded (company page for accounts, experience page for people). */
@RestController
@RequestMapping("/api")
public class LinkedInController {
    private final LinkedInService linkedin;
    private final LinkedInPreviewService previews;
    private final CurrentUser current;

    public LinkedInController(LinkedInService linkedin, LinkedInPreviewService previews, CurrentUser current) {
        this.linkedin = linkedin; this.previews = previews; this.current = current;
    }

    /** WhatsApp-style preview (title, description, picture) for a LinkedIn link, shown when hovering it. */
    @GetMapping("/linkedin/preview")
    public Map<String, Object> preview(@RequestParam String url) { current.get(); return previews.preview(url); }

    @GetMapping("/accounts/{id}/linkedin")
    public Map<String, Object> forAccount(@PathVariable UUID id) { return linkedin.forAccount(id, current.get()); }

    @PutMapping("/accounts/{id}/linkedin")
    public void saveCompany(@PathVariable UUID id, @RequestBody LinkedInService.Upload body) { linkedin.saveCompany(id, body, current.get()); }

    @PutMapping("/stakeholders/{id}/linkedin")
    public void saveStakeholder(@PathVariable UUID id, @RequestBody LinkedInService.Upload body) { linkedin.saveStakeholder(id, body, current.get()); }
}