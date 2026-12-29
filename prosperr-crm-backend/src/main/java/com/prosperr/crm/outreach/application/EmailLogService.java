package com.prosperr.crm.outreach.application;

import com.prosperr.crm.account.api.AccountApi;
import com.prosperr.crm.account.api.AccountGuard;
import com.prosperr.crm.account.api.AccountView;
import com.prosperr.crm.account.api.StakeholderApi;
import com.prosperr.crm.account.api.StakeholderView;
import com.prosperr.crm.config.api.ConfigApi;
import com.prosperr.crm.identity.api.UserDirectory;
import com.prosperr.crm.identity.api.UserView;
import com.prosperr.crm.outreach.domain.MergeContext;
import com.prosperr.crm.outreach.domain.TemplateRenderer;
import com.prosperr.crm.prospecting.api.ActivityApi;
import com.prosperr.crm.shared.config.CrmProperties;
import com.prosperr.crm.shared.domain.ActivityType;
import com.prosperr.crm.shared.domain.DomainException;
import com.prosperr.crm.shared.domain.Role;
import com.prosperr.crm.shared.domain.Zone;
import com.prosperr.crm.shared.jdbc.Db;
import com.prosperr.crm.shared.security.Action;
import com.prosperr.crm.shared.security.Actor;
import com.prosperr.crm.shared.web.ForbiddenException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * Emails a BDR sends by hand from the stakeholder panel:
 * pick a template (admin's or their own) → it is filled in for that stakeholder → sent from Gmail / Outlook → "Log this mail".
 * The log keeps the order of mails per stakeholder (mail #1, #2, …) and per account.
 */
@Service
public class EmailLogService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Set<String> VIA = Set.of("GMAIL", "OUTLOOK", "MAIL_APP", "OTHER");

    private final NamedParameterJdbcTemplate jdbc;
    private final StakeholderApi stakeholders;
    private final AccountApi accounts;
    private final AccountGuard guard;
    private final ActivityApi activities;
    private final UserDirectory users;
    private final ConfigApi config;
    private final TemplateService templates;
    private final CrmProperties props;
    private final Clock clock;

    public EmailLogService(NamedParameterJdbcTemplate jdbc, StakeholderApi stakeholders, AccountApi accounts, AccountGuard guard,
                           ActivityApi activities, UserDirectory users, ConfigApi config, TemplateService templates,
                           CrmProperties props, Clock clock) {
        this.jdbc = jdbc; this.stakeholders = stakeholders; this.accounts = accounts; this.guard = guard;
        this.activities = activities; this.users = users; this.config = config; this.templates = templates;
        this.props = props; this.clock = clock;
    }

    // ------------------------------------------------------------------ fill a template for one stakeholder

    public record Rendered(UUID templateId, String templateName, String to, String subject, String body, int nextMailNo) {}

    public Rendered render(UUID stakeholderId, UUID templateId, Actor actor) {
        StakeholderView s = stakeholders.get(stakeholderId);
        AccountView a = accounts.get(s.accountId());
        requireCanEmail(s, a, actor);
        Map<String, Object> t = templates.requireUsable(templateId, actor);
        UserView me = users.get(actor.userId());
        MergeContext ctx = new MergeContext(s.firstName(), a.name(), s.designation(), me.firstName(), me.fullName(), me.phone(),
                config.text("product_link", null), props.app().frontendUrl() + "/accounts/" + a.id() + "#s-" + s.id(),
                "soon", s.department(), false);
        TemplateRenderer.Rendered r = templates.renderer().render((String) t.get("subject"), (String) t.get("body"), ctx);
        return new Rendered(templateId, (String) t.get("name"), primaryEmail(s), r.subject(), r.body(), countFor(stakeholderId) + 1);
    }

    // ------------------------------------------------------------------ "Log this mail"

    public record LogMail(UUID stakeholderId, UUID templateId, String toAddress, String subject, String body, String sentVia,
                          Instant sentAt) {}

    @Transactional
    public Map<String, Object> log(LogMail m, Actor actor) {
        if (m.stakeholderId() == null) throw new DomainException("EMAIL_LOG_INVALID", "Pick the stakeholder the mail went to");
        if (m.subject() == null || m.subject().isBlank()) throw new DomainException("EMAIL_LOG_INVALID", "Subject is required");
        StakeholderView s = stakeholders.get(m.stakeholderId());
        AccountView a = accounts.get(s.accountId());
        requireCanEmail(s, a, actor);
        String templateName = null;
        if (m.templateId() != null) templateName = (String) templates.requireUsable(m.templateId(), actor).get("name");
        String via = m.sentVia() == null ? "GMAIL" : m.sentVia().toUpperCase(Locale.ROOT);
        if (!VIA.contains(via)) via = "OTHER";
        Instant at = m.sentAt() == null ? Instant.now(clock) : m.sentAt();
        String to = m.toAddress() == null || m.toAddress().isBlank() ? primaryEmail(s) : m.toAddress().strip();

        int mailNo = countFor(s.id()) + 1;
        String remarks = "Email #" + mailNo + ": " + m.subject().strip() + (templateName == null ? "" : " (template: " + templateName + ")");
        UUID activityId = activities.log(new ActivityApi.NewActivity(a.id(), s.id(), null, null, null, null, ActivityType.EMAIL,
                null, remarks, at, actor.userId()));

        UUID id = jdbc.queryForObject("""
                INSERT INTO crm.email_log (account_id, stakeholder_id, template_id, template_name, to_address, subject, body, sent_via,
                                           activity_id, sent_at, logged_by)
                VALUES (:a, :s, :t, :tn, :to, :sub, :body, :via, :act, :at, :by) RETURNING id""",
                new MapSqlParameterSource().addValue("a", a.id()).addValue("s", s.id()).addValue("t", m.templateId())
                        .addValue("tn", templateName).addValue("to", to).addValue("sub", m.subject().strip()).addValue("body", m.body())
                        .addValue("via", via).addValue("act", activityId).addValue("at", Db.ts(at)).addValue("by", actor.userId()),
                UUID.class);
        return Map.of("id", id, "mailNo", mailNo, "activityId", activityId);
    }

    @Transactional
    public void delete(UUID id, Actor actor) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT logged_by, activity_id FROM crm.email_log WHERE id = :id", Map.of("id", id));
        if (rows.isEmpty()) return;
        UUID by = (UUID) rows.get(0).get("logged_by");
        boolean leader = actor.role() == Role.ADMIN || actor.role() == Role.MANAGER;
        if (!leader && !actor.userId().equals(by)) throw new ForbiddenException("You can only remove mails you logged");
        UUID activityId = (UUID) rows.get(0).get("activity_id");
        jdbc.update("DELETE FROM crm.email_log WHERE id = :id", Map.of("id", id));
        if (activityId != null) jdbc.update("DELETE FROM crm.activity WHERE id = :id", Map.of("id", activityId));
    }

    // ------------------------------------------------------------------ the logs page

    /**
     * Every mail sent to stakeholders — logged by hand from the panel ({@code source = MANUAL}) and sent by an automated
     * sequence ({@code source = SEQUENCE}) — newest first. {@code mailNo} is the mail's position for that stakeholder
     * (1 = first mail they ever got), counted across both sources.
     * A BDR only sees the mails they sent; managers and admins see everyone's and can filter by BDR.
     */
    public List<Map<String, Object>> list(UUID accountId, UUID stakeholderId, UUID ownerId, LocalDate from, LocalDate to,
                                          String q, Actor actor) {
        UUID owner = actor.role() == Role.BDR || actor.role() == Role.AE ? actor.userId() : ownerId;
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("account", accountId).addValue("stakeholder", stakeholderId).addValue("owner", owner)
                .addValue("from", from == null ? null : Db.ts(from.atStartOfDay(IST).toInstant()))
                .addValue("to", to == null ? null : Db.ts(to.plusDays(1).atStartOfDay(IST).toInstant()))
                .addValue("q", q == null || q.isBlank() ? null : "%" + q.strip().toLowerCase(Locale.ROOT) + "%");
        return jdbc.queryForList("""
                WITH mails AS (
                    SELECT l.id, 'MANUAL' AS source, l.account_id, l.stakeholder_id, l.template_id, l.template_name, l.to_address,
                           l.subject, l.body, l.sent_via, l.sent_at, l.logged_by
                      FROM crm.email_log l
                    UNION ALL
                    SELECT m.id, 'SEQUENCE', st.account_id, m.stakeholder_id, ss.template_id, et.name, m.to_address,
                           m.subject, m.body_rendered, 'SEQUENCE', m.sent_at, m.sender_user_id
                      FROM crm.email_message m
                      JOIN crm.stakeholder st ON st.id = m.stakeholder_id
                      LEFT JOIN crm.sequence_step ss ON ss.id = m.sequence_step_id
                      LEFT JOIN crm.email_template et ON et.id = ss.template_id
                     WHERE m.direction = 'OUTBOUND' AND m.status = 'SENT' AND m.sent_at IS NOT NULL
                       AND (ss.recipient IS NULL OR ss.recipient <> 'BDR')
                ), numbered AS (
                    SELECT mails.*,
                           row_number() OVER (PARTITION BY stakeholder_id ORDER BY sent_at, id) AS mail_no,
                           count(*)     OVER (PARTITION BY stakeholder_id)                     AS mails_to_stakeholder
                      FROM mails
                )
                SELECT n.id, n.source, n.account_id AS "accountId", a.name AS "accountName",
                       n.stakeholder_id AS "stakeholderId",
                       trim(st.first_name || ' ' || coalesce(st.last_name, '')) AS "stakeholderName",
                       st.designation AS "designation", n.to_address AS "toAddress", n.subject, n.body,
                       n.template_id AS "templateId", n.template_name AS "templateName", n.sent_via AS "sentVia",
                       n.sent_at AS "sentAt", n.logged_by AS "loggedById", u.full_name AS "loggedByName",
                       n.mail_no AS "mailNo", n.mails_to_stakeholder AS "mailsToStakeholder"
                  FROM numbered n
                  JOIN crm.account a      ON a.id = n.account_id
                  JOIN crm.stakeholder st ON st.id = n.stakeholder_id
                  LEFT JOIN crm.app_user u ON u.id = n.logged_by
                 WHERE (CAST(:account AS uuid) IS NULL OR n.account_id = CAST(:account AS uuid))
                   AND (CAST(:stakeholder AS uuid) IS NULL OR n.stakeholder_id = CAST(:stakeholder AS uuid))
                   AND (CAST(:owner AS uuid) IS NULL OR n.logged_by = CAST(:owner AS uuid))
                   AND (CAST(:from AS timestamptz) IS NULL OR n.sent_at >= CAST(:from AS timestamptz))
                   AND (CAST(:to AS timestamptz) IS NULL OR n.sent_at < CAST(:to AS timestamptz))
                   AND (CAST(:q AS text) IS NULL OR lower(a.name) LIKE CAST(:q AS text) OR lower(n.subject) LIKE CAST(:q AS text)
                        OR lower(st.first_name || ' ' || coalesce(st.last_name, '')) LIKE CAST(:q AS text))
                 ORDER BY n.sent_at DESC
                 LIMIT 1000""", p);
    }

    /**
     * Every call logged on a stakeholder, newest first, numbered per person (#1, #2 …) like the mails. BDRs and AEs
     * see their own calls; managers and admins see everyone's, or one person's with ownerId.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> callLogs(UUID accountId, UUID stakeholderId, UUID ownerId, LocalDate from, LocalDate to,
                                              String q, Actor actor) {
        UUID owner = actor.role() == Role.BDR || actor.role() == Role.AE ? actor.userId() : ownerId;
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("account", accountId).addValue("stakeholder", stakeholderId).addValue("owner", owner)
                .addValue("from", from == null ? null : Db.ts(from.atStartOfDay(IST).toInstant()))
                .addValue("to", to == null ? null : Db.ts(to.plusDays(1).atStartOfDay(IST).toInstant()))
                .addValue("q", q == null || q.isBlank() ? null : "%" + q.strip().toLowerCase(Locale.ROOT) + "%");
        return jdbc.queryForList("""
                WITH calls AS (
                    SELECT c.id, c.account_id, c.stakeholder_id, c.phone_id, c.call_outcome_id, c.remarks, c.occurred_at, c.logged_by,
                           row_number() OVER (PARTITION BY coalesce(c.stakeholder_id, c.account_id) ORDER BY c.occurred_at, c.id) AS call_no,
                           count(*)     OVER (PARTITION BY coalesce(c.stakeholder_id, c.account_id))                         AS calls_to_stakeholder
                      FROM crm.activity c
                     WHERE c.type = 'CALL'
                )
                SELECT c.id, c.account_id AS "accountId", a.name AS "accountName", c.stakeholder_id AS "stakeholderId",
                       coalesce(trim(st.first_name || ' ' || coalesce(st.last_name, '')), 'Deleted stakeholder') AS "stakeholderName",
                       st.designation AS "designation", ph.phone_raw AS "phone", pv.label AS "outcome", pv.code AS "outcomeCode",
                       c.remarks, c.occurred_at AS "calledAt", c.logged_by AS "loggedById", u.full_name AS "loggedByName",
                       c.call_no AS "callNo", c.calls_to_stakeholder AS "callsToStakeholder"
                  FROM calls c
                  JOIN crm.account a ON a.id = c.account_id
                  LEFT JOIN crm.stakeholder st ON st.id = c.stakeholder_id
                  LEFT JOIN crm.stakeholder_phone ph ON ph.id = c.phone_id
                  LEFT JOIN crm.picklist_value pv ON pv.id = c.call_outcome_id
                  LEFT JOIN crm.app_user u ON u.id = c.logged_by
                 WHERE (CAST(:account AS uuid) IS NULL OR c.account_id = CAST(:account AS uuid))
                   AND (CAST(:stakeholder AS uuid) IS NULL OR c.stakeholder_id = CAST(:stakeholder AS uuid))
                   AND (CAST(:owner AS uuid) IS NULL OR c.logged_by = CAST(:owner AS uuid))
                   AND (CAST(:from AS timestamptz) IS NULL OR c.occurred_at >= CAST(:from AS timestamptz))
                   AND (CAST(:to AS timestamptz) IS NULL OR c.occurred_at < CAST(:to AS timestamptz))
                   AND (CAST(:q AS text) IS NULL OR lower(a.name) LIKE CAST(:q AS text) OR lower(coalesce(c.remarks, '')) LIKE CAST(:q AS text)
                        OR lower(st.first_name || ' ' || coalesce(st.last_name, '')) LIKE CAST(:q AS text))
                 ORDER BY c.occurred_at DESC
                 LIMIT 1000""", p);
    }

    // ------------------------------------------------------------------ helpers

    private void requireCanEmail(StakeholderView s, AccountView a, Actor actor) {
        guard.require(actor, a.zone() == Zone.PROSPECTING ? Action.WORK_PROSPECT : Action.LOG_ACTIVITY, a.id());
        if (actor.role() == Role.BDR && a.zone() == Zone.PROSPECTING && s.bdrOwnerId() != null && !s.bdrOwnerId().equals(actor.userId())) {
            throw new ForbiddenException("This contact belongs to another BDR");
        }
        if (s.doNotContact()) throw new DomainException("DO_NOT_CONTACT", s.firstName() + " is marked do-not-contact");
    }

    private int countFor(UUID stakeholderId) {
        Integer n = jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM crm.email_log WHERE stakeholder_id = :s)
                     + (SELECT count(*) FROM crm.email_message m LEFT JOIN crm.sequence_step ss ON ss.id = m.sequence_step_id
                         WHERE m.stakeholder_id = :s AND m.direction = 'OUTBOUND' AND m.status = 'SENT'
                           AND (ss.recipient IS NULL OR ss.recipient <> 'BDR'))""",
                Map.of("s", stakeholderId), Integer.class);
        return n == null ? 0 : n;
    }

    private static String primaryEmail(StakeholderView s) {
        return s.primaryEmail().map(StakeholderView.EmailView::email)
                .orElse(s.emails().isEmpty() ? null : s.emails().get(0).email());
    }
}
