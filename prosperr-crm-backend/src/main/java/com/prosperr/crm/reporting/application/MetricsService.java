package com.prosperr.crm.reporting.application;

import com.prosperr.crm.shared.domain.Ist;
import com.prosperr.crm.shared.jdbc.Db;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The monthly AE and BDR metrics tables that leadership used to keep in sheets.
 * MTD columns count meetings that were completed in the chosen month. "Today" and "week" columns only make sense
 * for the current month, so the page hides them for past months.
 */
@Service
public class MetricsService {
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public MetricsService(NamedParameterJdbcTemplate jdbc, Clock clock) { this.jdbc = jdbc; this.clock = clock; }

    public Map<String, Object> month(YearMonth month) {
        LocalDate today = LocalDate.now(clock.withZone(Ist.ZONE));
        YearMonth ym = month == null ? YearMonth.from(today) : month;
        LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        var p = new MapSqlParameterSource()
                .addValue("m0", Db.ts(ym.atDay(1).atStartOfDay(Ist.ZONE).toInstant()))
                .addValue("m1", Db.ts(ym.plusMonths(1).atDay(1).atStartOfDay(Ist.ZONE).toInstant()))
                .addValue("d0", Db.ts(today.atStartOfDay(Ist.ZONE).toInstant()))
                .addValue("d1", Db.ts(today.plusDays(1).atStartOfDay(Ist.ZONE).toInstant()))
                .addValue("w0", Db.ts(weekStart.atStartOfDay(Ist.ZONE).toInstant()))
                .addValue("ms", ym.atDay(1))
                .addValue("me", ym.plusMonths(1).atDay(1));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("month", ym.toString());
        out.put("current", ym.equals(YearMonth.from(today)));
        out.put("ae", ae(p));
        out.put("bdr", bdr(p));
        return out;
    }

    /** An L1 counts as conducted today once its outcome is recorded today as completed (not a no-show or reschedule). */
    private static final String L1_CONDUCTED_TODAY = "m.level = 'L1' AND m.status = 'COMPLETED' AND m.outcome_recorded_at >= :d0 AND m.outcome_recorded_at < :d1";
    private static final String IN_MONTH = "m.scheduled_start >= :m0 AND m.scheduled_start < :m1";

    private List<Map<String, Object>> ae(MapSqlParameterSource p) {
        return jdbc.queryForList("""
                SELECT u.id AS "userId", u.full_name AS "name",
                  (SELECT count(*) FROM crm.meeting m WHERE m.ae_id = u.id AND %1$s)                              AS "l1Today",
                  (SELECT count(*) FROM crm.meeting m WHERE m.ae_id = u.id AND m.level = 'L1' AND m.status = 'COMPLETED' AND %2$s) AS "l1Mtd",
                  (SELECT count(*) FROM crm.account a WHERE a.ae_owner_id = u.id AND a.account_status = 'INACTIVE'
                      AND a.inactive_since >= :m0 AND a.inactive_since < :m1)                                    AS "l1Dropped",
                  (SELECT count(*) FROM crm.meeting m WHERE m.ae_id = u.id AND m.status = 'COMPLETED' AND %2$s
                      AND (m.level = 'L2' OR (m.level = 'L1' AND m.also_completes_l2)))                          AS "l2Mtd",
                  (SELECT count(*) FROM crm.meeting m WHERE m.ae_id = u.id AND m.level = 'L3' AND m.status = 'COMPLETED' AND %2$s) AS "l3Mtd",
                  (SELECT count(*) FROM crm.opportunity o JOIN crm.account a ON a.id = o.account_id
                    WHERE a.ae_owner_id = u.id AND o.stage IN ('WON','IMPLEMENTATION')
                      AND o.closed_at >= :m0 AND o.closed_at < :m1)                                              AS "closures",
                  (SELECT sum(o.license_count) FROM crm.opportunity o JOIN crm.account a ON a.id = o.account_id
                    WHERE a.ae_owner_id = u.id AND o.stage IN ('WON','IMPLEMENTATION')
                      AND o.closed_at >= :m0 AND o.closed_at < :m1)                                              AS "licenses"
                  FROM crm.app_user u
                 WHERE u.is_active AND (u.role = 'AE' OR 'AE' = ANY (u.extra_roles))
                 ORDER BY u.full_name""".formatted(L1_CONDUCTED_TODAY, IN_MONTH), p);
    }

    private List<Map<String, Object>> bdr(MapSqlParameterSource p) {
        // A BDR is credited with an L1 they booked, or one on an account whose SQL credit is theirs
        // (an AE reschedule books the new meeting under the AE's name).
        String mine = "FROM crm.meeting m JOIN crm.account a ON a.id = m.account_id WHERE (m.booked_by = u.id OR a.sql_credit_bdr_id = u.id) AND ";
        return jdbc.queryForList("""
                SELECT u.id AS "userId", u.full_name AS "name",
                  (SELECT count(*) %1$s %2$s)                                                                    AS "l1Today",
                  (SELECT count(*) %1$s m.level = 'L1' AND m.rescheduled_from_id IS NULL
                      AND m.booked_on >= :d0 AND m.booked_on < :d1)                                              AS "l1BookedToday",
                  (SELECT count(*) %1$s m.level = 'L1' AND m.status = 'COMPLETED'
                      AND m.scheduled_start >= :w0 AND m.scheduled_start < :d1)                                  AS "l1DoneWeek",
                  (SELECT count(*) %1$s m.level = 'L1' AND m.status = 'COMPLETED' AND %3$s)                      AS "l1DoneMonth",
                  coalesce(
                    (SELECT t.target_value FROM crm.target t WHERE t.user_id = u.id AND t.metric = 'L1_DONE'
                        AND t.period_type = 'MONTH' AND t.period_start = CAST(:ms AS date) LIMIT 1),
                    (SELECT sum(t.target_value) FROM crm.target t WHERE t.user_id = u.id AND t.metric = 'L1_DONE'
                        AND t.period_type = 'WEEK' AND t.period_start >= CAST(:ms AS date) AND t.period_start < CAST(:me AS date))
                  )                                                                                              AS "target",
                  (SELECT count(*) %1$s m.level = 'L1' AND (m.status = 'RESCHEDULED' OR m.outcome = 'RESCHEDULED') AND %3$s) AS "l1RescheduledMtd"
                  FROM crm.app_user u
                 WHERE u.is_active AND (u.role = 'BDR' OR 'BDR' = ANY (u.extra_roles))
                 ORDER BY u.full_name""".formatted(mine, L1_CONDUCTED_TODAY, IN_MONTH), p);
    }
}