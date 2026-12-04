package com.prosperr.crm.account.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prosperr.crm.shared.domain.DomainException;
import com.prosperr.crm.shared.security.Action;
import com.prosperr.crm.shared.security.Actor;
import com.prosperr.crm.shared.web.ForbiddenException;
import com.prosperr.crm.shared.web.NotFoundException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Keeps what LinkedIn said about an account (company page) or a stakeholder (experience page). The BDR saves the page
 * and uploads it; the browser reads it and sends the values here. The account / stakeholder keep what the BDR entered,
 * so everyone can see where the two differ.
 */
@Service
public class LinkedInService {
    private static final Pattern COMPANY = Pattern.compile("^https?://(www\\.)?linkedin\\.com/(company|school|showcase)/[^/?#\\s]+/?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PROFILE = Pattern.compile("^https?://(www\\.)?linkedin\\.com/in/[^/?#\\s]+/?$", Pattern.CASE_INSENSITIVE);

    private final NamedParameterJdbcTemplate jdbc;
    private final AccountService accounts;
    private final ObjectMapper json;

    public LinkedInService(NamedParameterJdbcTemplate jdbc, AccountService accounts, ObjectMapper json) {
        this.jdbc = jdbc; this.accounts = accounts; this.json = json;
    }

    public record Upload(String url, Map<String, Object> data) {}

    /** The company snapshot and one per stakeholder, for the account page. */
    @Transactional(readOnly = true)
    public Map<String, Object> forAccount(UUID accountId, Actor viewer) {
        accounts.require(viewer, Action.VIEW_PIPELINE, accountId);
        Map<String, Object> people = new HashMap<>();
        Map<String, Object> company = null;
        for (Map<String, Object> r : jdbc.queryForList("""
                SELECT ls.stakeholder_id, ls.url, ls.data::text AS data, u.full_name AS uploaded_by, ls.uploaded_at
                  FROM crm.linkedin_snapshot ls JOIN crm.app_user u ON u.id = ls.uploaded_by
                 WHERE ls.account_id = :a""", Map.of("a", accountId))) {
            Map<String, Object> snap = new LinkedHashMap<>();
            snap.put("url", r.get("url"));
            snap.put("data", parse((String) r.get("data")));
            snap.put("uploadedBy", r.get("uploaded_by"));
            snap.put("uploadedAt", r.get("uploaded_at"));
            if (r.get("stakeholder_id") == null) company = snap; else people.put(r.get("stakeholder_id").toString(), snap);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("account", company);
        out.put("stakeholders", people);
        return out;
    }

    @Transactional
    public void saveCompany(UUID accountId, Upload u, Actor actor) {
        requireEdit(actor, accountId);
        String url = check(u, COMPANY, "Use the company's LinkedIn link, like https://www.linkedin.com/company/acme/");
        int n = jdbc.update("""
                UPDATE crm.linkedin_snapshot SET url = :url, data = CAST(:d AS jsonb), uploaded_by = :by, uploaded_at = now()
                 WHERE account_id = :a AND stakeholder_id IS NULL""", params(accountId, null, url, u, actor));
        if (n == 0) jdbc.update("""
                INSERT INTO crm.linkedin_snapshot (account_id, url, data, uploaded_by)
                VALUES (:a, :url, CAST(:d AS jsonb), :by)""", params(accountId, null, url, u, actor));
    }

    @Transactional
    public void saveStakeholder(UUID stakeholderId, Upload u, Actor actor) {
        List<UUID> acc = jdbc.queryForList("SELECT account_id FROM crm.stakeholder WHERE id = :s", Map.of("s", stakeholderId), UUID.class);
        if (acc.isEmpty()) throw new NotFoundException("Stakeholder", stakeholderId);
        UUID accountId = acc.get(0);
        requireEdit(actor, accountId);
        String url = check(u, PROFILE, "Use the person's LinkedIn link, like https://www.linkedin.com/in/name/");
        int n = jdbc.update("""
                UPDATE crm.linkedin_snapshot SET url = :url, data = CAST(:d AS jsonb), uploaded_by = :by, uploaded_at = now()
                 WHERE stakeholder_id = :s""", params(accountId, stakeholderId, url, u, actor));
        if (n == 0) jdbc.update("""
                INSERT INTO crm.linkedin_snapshot (account_id, stakeholder_id, url, data, uploaded_by)
                VALUES (:a, :s, :url, CAST(:d AS jsonb), :by)""", params(accountId, stakeholderId, url, u, actor));
    }

    private void requireEdit(Actor actor, UUID accountId) {
        if (accounts.can(actor, Action.WORK_PROSPECT, accountId) || accounts.can(actor, Action.ADD_STAKEHOLDER, accountId)
                || accounts.can(actor, Action.UPDATE_ENGAGEMENT, accountId)) return;
        throw new ForbiddenException("You cannot update LinkedIn details on this account");
    }

    private static String check(Upload u, Pattern p, String message) {
        String url = u == null || u.url() == null ? "" : u.url().trim();
        if (!p.matcher(url).matches()) throw new DomainException("LINKEDIN_URL", message);
        return url;
    }

    private MapSqlParameterSource params(UUID accountId, UUID stakeholderId, String url, Upload u, Actor actor) {
        String data;
        try { data = json.writeValueAsString(u.data() == null ? Map.of() : u.data()); }
        catch (Exception e) { throw new DomainException("LINKEDIN_DATA", "Couldn't read the LinkedIn details"); }
        if (data.length() > 20_000) throw new DomainException("LINKEDIN_DATA", "The LinkedIn details are too large");
        return new MapSqlParameterSource().addValue("a", accountId).addValue("s", stakeholderId).addValue("url", url)
                .addValue("d", data).addValue("by", actor.userId());
    }

    private Map<String, Object> parse(String s) {
        try { return json.readValue(s, new TypeReference<Map<String, Object>>() {}); }
        catch (Exception e) { return Map.of(); }
    }
}