package com.prosperr.crm.account.web;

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
    private final CurrentUser current;

    public LinkedInController(LinkedInService linkedin, CurrentUser current) { this.linkedin = linkedin; this.current = current; }

    @GetMapping("/accounts/{id}/linkedin")
    public Map<String, Object> forAccount(@PathVariable UUID id) { return linkedin.forAccount(id, current.get()); }

    @PutMapping("/accounts/{id}/linkedin")
    public void saveCompany(@PathVariable UUID id, @RequestBody LinkedInService.Upload body) { linkedin.saveCompany(id, body, current.get()); }

    @PutMapping("/stakeholders/{id}/linkedin")
    public void saveStakeholder(@PathVariable UUID id, @RequestBody LinkedInService.Upload body) { linkedin.saveStakeholder(id, body, current.get()); }
}