package com.prosperr.crm.outreach.application;

import com.prosperr.crm.outreach.domain.MergeContext;
import com.prosperr.crm.outreach.domain.TemplateRenderer;
import com.prosperr.crm.shared.domain.DomainException;
import com.prosperr.crm.shared.domain.Role;
import com.prosperr.crm.shared.security.Actor;
import com.prosperr.crm.shared.web.ForbiddenException;
import com.prosperr.crm.shared.web.NotFoundException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Email templates and snippets.
 * <ul>
 *   <li>Admin / company templates: {@code owner_user_id IS NULL}. Admins and managers create and edit them; every BDR sees them.</li>
 *   <li>BDR templates: {@code owner_user_id = the BDR}. Only that BDR sees and edits them.</li>
 * </ul>
 */
@Service
public class TemplateService {
    private final NamedParameterJdbcTemplate jdbc;
    public TemplateService(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    private static final String COLS = """
            t.id, t.code, t.name, t.subject, t.body, t.is_internal AS "internal", t.is_active AS "active", t.version,
            t.owner_user_id AS "ownerId", u.full_name AS "ownerName", t.updated_at AS "updatedAt",
            CASE WHEN t.owner_user_id IS NULL THEN 'ADMIN' ELSE 'MINE' END AS "scope"
            """;

    // ------------------------------------------------------------------ admin settings screen

    /** Company templates only (Settings → Email templates). BDRs' personal templates are not listed here. */
    public List<Map<String, Object>> templates() {
        return jdbc.queryForList("SELECT " + COLS + " FROM crm.email_template t LEFT JOIN crm.app_user u ON u.id = t.owner_user_id "
                + "WHERE t.owner_user_id IS NULL ORDER BY t.is_internal, t.code", Map.of());
    }

    public List<Map<String, Object>> snippets() {
        return jdbc.queryForList("SELECT id, code, variant, content, is_active AS \"active\" FROM crm.email_snippet ORDER BY code, variant", Map.of());
    }

    public record TemplateUpdate(String name, String subject, String body, Boolean active) {}

    @Transactional
    public void updateTemplate(String code, TemplateUpdate u, UUID by) {
        jdbc.update("""
                UPDATE crm.email_template SET name = coalesce(:n, name), subject = coalesce(:s, subject), body = coalesce(:b, body),
                  is_active = coalesce(:a, is_active), updated_by = :by, updated_at = now(), version = version + 1
                WHERE code = :c AND owner_user_id IS NULL""",
                new MapSqlParameterSource().addValue("n", u.name()).addValue("s", u.subject()).addValue("b", u.body())
                        .addValue("a", u.active()).addValue("by", by).addValue("c", code));
    }

    @Transactional
    public void upsertSnippet(String code, String variant, String content) {
        jdbc.update("""
                INSERT INTO crm.email_snippet (code, variant, content) VALUES (:c, :v, :t)
                ON CONFLICT (code, variant) DO UPDATE SET content = EXCLUDED.content, updated_at = now()""",
                Map.of("c", code, "v", variant, "t", content));
    }

    // ------------------------------------------------------------------ picker in the stakeholder panel

    /** What the email picker shows: every active admin template (not internal BDR alerts) plus the user's own templates. */
    public List<Map<String, Object>> available(Actor actor) {
        return jdbc.queryForList("SELECT " + COLS + """
                 FROM crm.email_template t LEFT JOIN crm.app_user u ON u.id = t.owner_user_id
                WHERE (t.owner_user_id IS NULL AND t.is_active AND NOT t.is_internal)
                   OR t.owner_user_id = :me
                ORDER BY CASE WHEN t.owner_user_id IS NULL THEN 0 ELSE 1 END, t.name""", Map.of("me", actor.userId()));
    }

    public record NewTemplate(String name, String subject, String body, Boolean shared) {}

    /**
     * A BDR's create always makes a personal template. An admin / manager can make a company template
     * ({@code shared = true}, the default for them) or a personal one.
     */
    @Transactional
    public Map<String, Object> create(NewTemplate t, Actor actor) {
        validate(t.name(), t.subject(), t.body());
        boolean leader = actor.role() == Role.ADMIN || actor.role() == Role.MANAGER;
        boolean company = leader && (t.shared() == null || t.shared());
        String code = (company ? "CUSTOM_" : "BDR_") + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
        UUID id = jdbc.queryForObject("""
                INSERT INTO crm.email_template (code, name, subject, body, is_internal, is_active, owner_user_id, updated_by)
                VALUES (:c, :n, :s, :b, false, true, :owner, :by) RETURNING id""",
                new MapSqlParameterSource().addValue("c", code).addValue("n", t.name().strip()).addValue("s", t.subject().strip())
                        .addValue("b", t.body()).addValue("owner", company ? null : actor.userId()).addValue("by", actor.userId()), UUID.class);
        return get(id);
    }

    @Transactional
    public Map<String, Object> update(UUID id, TemplateUpdate u, Actor actor) {
        requireCanEdit(id, actor);
        if (u.subject() != null && u.subject().isBlank()) throw new DomainException("TEMPLATE_INVALID", "Subject is required");
        if (u.name() != null && u.name().isBlank()) throw new DomainException("TEMPLATE_INVALID", "Name is required");
        jdbc.update("""
                UPDATE crm.email_template SET name = coalesce(:n, name), subject = coalesce(:s, subject), body = coalesce(:b, body),
                  is_active = coalesce(:a, is_active), updated_by = :by, updated_at = now(), version = version + 1 WHERE id = :id""",
                new MapSqlParameterSource().addValue("n", u.name()).addValue("s", u.subject()).addValue("b", u.body())
                        .addValue("a", u.active()).addValue("by", actor.userId()).addValue("id", id));
        return get(id);
    }

    @Transactional
    public void delete(UUID id, Actor actor) {
        requireCanEdit(id, actor);
        Map<String, Object> t = get(id);
        if (t.get("ownerId") == null && !((String) t.get("code")).startsWith("CUSTOM_")) {
            throw new DomainException("TEMPLATE_SYSTEM", "Built-in sequence templates can be switched off but not deleted");
        }
        Integer used = jdbc.queryForObject("SELECT count(*) FROM crm.sequence_step WHERE template_id = :id", Map.of("id", id), Integer.class);
        if (used != null && used > 0) {
            throw new DomainException("TEMPLATE_IN_USE", "This template is used by an email sequence; switch it off instead");
        }
        jdbc.update("DELETE FROM crm.email_template WHERE id = :id", Map.of("id", id));
    }

    public Map<String, Object> get(UUID id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT " + COLS
                + " FROM crm.email_template t LEFT JOIN crm.app_user u ON u.id = t.owner_user_id WHERE t.id = :id", Map.of("id", id));
        if (rows.isEmpty()) throw new NotFoundException("Email template", id);
        return rows.get(0);
    }

    /** May this user use the template in the picker? Admin templates: yes. Personal ones: only the owner. */
    public Map<String, Object> requireUsable(UUID id, Actor actor) {
        Map<String, Object> t = get(id);
        Object owner = t.get("ownerId");
        if (owner != null && !owner.equals(actor.userId())) throw new ForbiddenException("That template belongs to another user");
        if (Boolean.TRUE.equals(t.get("internal"))) throw new ForbiddenException("Internal templates can't be sent to stakeholders");
        return t;
    }

    private void requireCanEdit(UUID id, Actor actor) {
        Map<String, Object> t = get(id);
        Object owner = t.get("ownerId");
        boolean leader = actor.role() == Role.ADMIN || actor.role() == Role.MANAGER;
        if (owner == null ? !leader : !owner.equals(actor.userId())) {
            throw new ForbiddenException(owner == null ? "Only admins can change company templates" : "You can only change your own templates");
        }
    }

    private static void validate(String name, String subject, String body) {
        if (name == null || name.isBlank()) throw new DomainException("TEMPLATE_INVALID", "Name is required");
        if (subject == null || subject.isBlank()) throw new DomainException("TEMPLATE_INVALID", "Subject is required");
        if (body == null || body.isBlank()) throw new DomainException("TEMPLATE_INVALID", "Body is required");
    }

    // ------------------------------------------------------------------ rendering

    public TemplateRenderer renderer() {
        Map<String, Map<String, String>> m = new HashMap<>();
        jdbc.query("SELECT code, variant, content FROM crm.email_snippet WHERE is_active", Map.of(), rs -> {
            m.computeIfAbsent(rs.getString(1), k -> new HashMap<>()).put(rs.getString(2), rs.getString(3));
        });
        return new TemplateRenderer(m);
    }

    public TemplateRenderer.Rendered render(UUID templateId, MergeContext ctx) {
        Map<String, Object> t = jdbc.queryForMap("SELECT subject, body FROM crm.email_template WHERE id = :id", Map.of("id", templateId));
        return renderer().render((String) t.get("subject"), (String) t.get("body"), ctx);
    }
}