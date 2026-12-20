package com.supportpulse.analytics;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.Permission;
import com.supportpulse.identity.Role;
import com.supportpulse.shared.ApiException;
import com.supportpulse.sla.SlaOutcomes;
import com.supportpulse.sla.SlaOutcomes.Outcome;

/**
 * The figures on the analytics page. Each one is defined in docs/ANALYTICS.md, and the
 * definition is shown next to it. Computed from tickets and their history on every request, so
 * nothing can go stale. Agents see their own teams only, and nobody sees figures per agent.
 */
@Service
class AnalyticsService {

	static final List<Integer> PERIODS = List.of(4, 12, 26);

	record TeamRef(UUID id, String name) {
	}

	/** Hours of business time. {@code met} and {@code count} are timers that ended. */
	record Timing(int count, int met, Double medianHours, Double p90Hours) {
	}

	record Reopened(long resolved, long reopened) {
	}

	record Ratings(long good, long okay, long poor) {
	}

	record Totals(long created, long resolved, long backlogNow, long overdueNow, Timing firstResponse, Timing resolution,
			Reopened reopened, Ratings ratings) {
	}

	/** One week, from Monday in the organisation's time zone. {@code partial}: it isn't over yet. */
	record Week(LocalDate start, boolean partial, long created, long resolved, long backlog, Timing firstResponse,
			Timing resolution) {
	}

	record Category(String name, long created, Double medianResolutionHours) {
	}

	record Report(int weeks, LocalDate from, String timeZone, boolean ownTeamsOnly, List<TeamRef> teams, UUID team,
			Totals totals, List<Week> byWeek, List<Category> categories) {
	}

	/** One ticket in the export. */
	record TicketLine(String number, Instant createdAt, Instant resolvedAt, String status, String priority,
			String category, String team, String channel, Double firstResponseHours, Boolean firstResponseMet,
			Double resolutionHours, Boolean resolutionMet, boolean reopened, String rating) {
	}

	/** Which tickets count: {@code teams} is null for all of them. */
	private record Scope(UUID org, List<UUID> teams, Instant from, Instant to, ZoneId zone, List<LocalDate> weeks) {

		/** The shared condition on ticket t, after WHERE. Duplicates merged into another ticket never count. */
		String where() {
			return " t.organization_id = :org AND t.merged_into_id IS NULL"
					+ (teams == null ? "" : teams.isEmpty() ? " AND false" : " AND t.team_id IN (:teams)");
		}

		Map<String, Object> params() {
			Map<String, Object> p = new HashMap<>();
			p.put("org", org);
			p.put("from", Timestamp.from(from));
			p.put("to", Timestamp.from(to));
			p.put("zone", zone.getId());
			if (teams != null && !teams.isEmpty()) {
				p.put("teams", teams);
			}
			return p;
		}

		LocalDate weekOf(Instant at) {
			return monday(at.atZone(zone).toLocalDate());
		}
	}

	private final JdbcClient jdbc;
	private final SlaOutcomes outcomes;

	AnalyticsService(JdbcClient jdbc, SlaOutcomes outcomes) {
		this.jdbc = jdbc;
		this.outcomes = outcomes;
	}

	private static LocalDate monday(LocalDate day) {
		return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
	}

	private List<TeamRef> visibleTeams(CurrentMember member) {
		boolean own = member.role() == Role.AGENT;
		return jdbc.sql("SELECT g.id, g.name FROM team g WHERE g.organization_id = :org AND g.archived_at IS NULL"
				+ (own ? " AND EXISTS (SELECT 1 FROM team_member m WHERE m.team_id = g.id AND m.user_id = :me)" : "")
				+ " ORDER BY lower(g.name)")
			.param("org", member.organizationId())
			.param("me", member.userId())
			.query((rs, n) -> new TeamRef(rs.getObject(1, UUID.class), rs.getString(2)))
			.list();
	}

	ZoneId zone(CurrentMember member) {
		return ZoneId.of(jdbc.sql("SELECT time_zone FROM organization WHERE id = :org")
			.param("org", member.organizationId())
			.query(String.class)
			.single());
	}

	private Scope scope(CurrentMember member, int weeks, UUID team, List<TeamRef> visible, Instant now) {
		if (!PERIODS.contains(weeks)) {
			throw ApiException.badRequest("bad_period", "Choose 4, 12 or 26 weeks.");
		}
		if (team != null && visible.stream().noneMatch(v -> v.id().equals(team))) {
			throw new ApiException(HttpStatus.NOT_FOUND, "unknown_team", "Choose a team from the list.");
		}
		List<UUID> teams = team != null ? List.of(team)
				: member.role() == Role.AGENT ? visible.stream().map(TeamRef::id).toList() : null;
		ZoneId zone = zone(member);
		LocalDate thisWeek = monday(now.atZone(zone).toLocalDate());
		List<LocalDate> starts = new ArrayList<>();
		for (int i = weeks - 1; i >= 0; i--) {
			starts.add(thisWeek.minusWeeks(i));
		}
		return new Scope(member.organizationId(), teams, starts.get(0).atStartOfDay(zone).toInstant(), now, zone, starts);
	}

	@Transactional(readOnly = true)
	Report report(CurrentMember member, int weeks, UUID team, Instant now) {
		member.require(Permission.VIEW_ANALYTICS);
		List<TeamRef> visible = visibleTeams(member);
		Scope s = scope(member, weeks, team, visible, now);
		Map<LocalDate, Long> created = perWeek(s, "created_at");
		Map<LocalDate, Long> resolved = perWeek(s, "resolved_at");
		List<Outcome> ended = outcomes.stopped(s.org(), s.teams(), s.from(), s.to());

		List<Week> byWeek = new ArrayList<>();
		for (LocalDate start : s.weeks()) {
			Instant end = start.plusWeeks(1).atStartOfDay(s.zone()).toInstant();
			boolean partial = end.isAfter(now);
			List<Outcome> inWeek = ended.stream().filter(o -> s.weekOf(o.stoppedAt()).equals(start)).toList();
			byWeek.add(new Week(start, partial, created.getOrDefault(start, 0L), resolved.getOrDefault(start, 0L),
					backlog(s, partial ? now : end), timing(inWeek, "FIRST_RESPONSE"), timing(inWeek, "RESOLUTION")));
		}
		Totals totals = new Totals(sum(created), sum(resolved), byWeek.get(byWeek.size() - 1).backlog(), overdueNow(s),
				timing(ended, "FIRST_RESPONSE"), timing(ended, "RESOLUTION"), reopened(s), ratings(s));
		return new Report(weeks, s.weeks().get(0), s.zone().getId(), member.role() == Role.AGENT, visible, team, totals,
				byWeek, categories(s, ended));
	}

	private static long sum(Map<LocalDate, Long> counts) {
		return counts.values().stream().mapToLong(Long::longValue).sum();
	}

	/** {@code column} is one of our own column names, never user input. */
	private Map<LocalDate, Long> perWeek(Scope s, String column) {
		Map<LocalDate, Long> out = new HashMap<>();
		jdbc.sql("SELECT CAST(date_trunc('week', t." + column + " AT TIME ZONE :zone) AS date), count(*) FROM ticket t WHERE"
				+ s.where() + " AND t." + column + " >= :from AND t." + column + " < :to GROUP BY 1")
			.params(s.params())
			.query((rs, n) -> out.put(rs.getObject(1, LocalDate.class), rs.getLong(2)))
			.list();
		return out;
	}

	/** Tickets that were open at a moment, from each one's history: a reopened ticket is open again. */
	private long backlog(Scope s, Instant at) {
		return jdbc.sql("SELECT count(*) FROM ticket t WHERE" + s.where() + """
				  AND t.created_at < :at AND coalesce((SELECT e.to_value FROM ticket_event e
				        WHERE e.ticket_id = t.id AND e.kind = 'STATUS' AND e.created_at < :at
				        ORDER BY e.created_at DESC, e.id DESC LIMIT 1), 'NEW') NOT IN ('RESOLVED', 'CLOSED')
				""").params(s.params()).param("at", Timestamp.from(at)).query(Long.class).single();
	}

	private long overdueNow(Scope s) {
		return jdbc.sql("SELECT count(*) FROM ticket t WHERE" + s.where() + """
				  AND t.status NOT IN ('RESOLVED', 'CLOSED') AND EXISTS (SELECT 1 FROM sla_timer m
				        WHERE m.ticket_id = t.id AND m.stopped_at IS NULL AND m.breached_at IS NOT NULL)
				""").params(s.params()).query(Long.class).single();
	}

	private Reopened reopened(Scope s) {
		return jdbc.sql("""
				SELECT count(*), count(*) FILTER (WHERE EXISTS (SELECT 1 FROM ticket_event o
				         WHERE o.ticket_id = r.ticket_id AND o.kind = 'STATUS' AND o.from_value = 'RESOLVED'
				           AND o.to_value <> 'CLOSED' AND o.created_at >= r.first))
				FROM (SELECT e.ticket_id, min(e.created_at) AS first FROM ticket_event e JOIN ticket t ON t.id = e.ticket_id
				      WHERE
				""" + s.where() + """
				        AND e.kind = 'STATUS' AND e.to_value = 'RESOLVED' AND e.created_at >= :from AND e.created_at < :to
				      GROUP BY e.ticket_id) r
				""").params(s.params()).query((rs, n) -> new Reopened(rs.getLong(1), rs.getLong(2))).single();
	}

	private Ratings ratings(Scope s) {
		return jdbc.sql("""
				SELECT count(*) FILTER (WHERE r.score = 'GOOD'), count(*) FILTER (WHERE r.score = 'OKAY'),
				       count(*) FILTER (WHERE r.score = 'POOR')
				FROM satisfaction r JOIN ticket t ON t.id = r.ticket_id WHERE
				""" + s.where() + " AND r.created_at >= :from AND r.created_at < :to")
			.params(s.params())
			.query((rs, n) -> new Ratings(rs.getLong(1), rs.getLong(2), rs.getLong(3)))
			.single();
	}

	private List<Category> categories(Scope s, List<Outcome> ended) {
		Map<UUID, String> names = new HashMap<>();
		Map<String, List<Outcome>> byName = new HashMap<>();
		if (!ended.isEmpty()) {
			jdbc.sql("SELECT t.id, coalesce(c.name, 'No category') FROM ticket t LEFT JOIN ticket_category c ON c.id = t.category_id"
					+ " WHERE" + s.where() + " AND t.resolved_at >= :from")
				.params(s.params())
				.query((rs, n) -> names.put(rs.getObject(1, UUID.class), rs.getString(2)))
				.list();
		}
		for (Outcome o : ended) {
			String name = names.get(o.ticketId());
			if (name != null) {
				byName.computeIfAbsent(name, k -> new ArrayList<>()).add(o);
			}
		}
		return jdbc.sql("""
				SELECT coalesce(c.name, 'No category') AS name, count(*) AS created
				FROM ticket t LEFT JOIN ticket_category c ON c.id = t.category_id WHERE
				""" + s.where() + " AND t.created_at >= :from AND t.created_at < :to GROUP BY 1 ORDER BY 2 DESC, 1")
			.params(s.params())
			.query((rs, n) -> new Category(rs.getString(1), rs.getLong(2),
					timing(byName.getOrDefault(rs.getString(1), List.of()), "RESOLUTION").medianHours()))
			.list();
	}

	/** Every ticket created in the period, for the export. */
	@Transactional(readOnly = true)
	List<TicketLine> tickets(CurrentMember member, int weeks, UUID team, Instant now) {
		member.require(Permission.VIEW_ANALYTICS);
		Scope s = scope(member, weeks, team, visibleTeams(member), now);
		Map<String, Outcome> byTimer = new HashMap<>();
		outcomes.stopped(s.org(), s.teams(), s.from(), s.to()).forEach(o -> byTimer.put(o.ticketId() + o.kind(), o));
		return jdbc.sql("""
				SELECT t.id, t.number, t.created_at, t.resolved_at, t.status, t.priority, c.name AS category, g.name AS team,
				       t.channel, r.score,
				       EXISTS (SELECT 1 FROM ticket_event e WHERE e.ticket_id = t.id AND e.kind = 'STATUS'
				                 AND e.from_value = 'RESOLVED' AND e.to_value <> 'CLOSED') AS reopened
				FROM ticket t LEFT JOIN ticket_category c ON c.id = t.category_id LEFT JOIN team g ON g.id = t.team_id
				LEFT JOIN satisfaction r ON r.ticket_id = t.id WHERE
				""" + s.where() + " AND t.created_at >= :from AND t.created_at < :to ORDER BY t.created_at, t.id")
			.params(s.params())
			.query((rs, n) -> {
				UUID id = rs.getObject("id", UUID.class);
				Outcome first = byTimer.get(id + "FIRST_RESPONSE");
				Outcome done = byTimer.get(id + "RESOLUTION");
				Timestamp resolved = rs.getTimestamp("resolved_at");
				return new TicketLine(rs.getString("number"), rs.getTimestamp("created_at").toInstant(),
						resolved == null ? null : resolved.toInstant(), rs.getString("status"), rs.getString("priority"),
						rs.getString("category"), rs.getString("team"), rs.getString("channel"),
						first == null ? null : hours(first.elapsedSeconds()), first == null ? null : first.met(),
						done == null ? null : hours(done.elapsedSeconds()), done == null ? null : done.met(),
						rs.getBoolean("reopened"), rs.getString("score"));
			})
			.list();
	}

	static Timing timing(List<Outcome> all, String kind) {
		List<Outcome> of = all.stream().filter(o -> o.kind().equals(kind)).toList();
		long[] sorted = of.stream().mapToLong(Outcome::elapsedSeconds).sorted().toArray();
		return new Timing(sorted.length, (int) of.stream().filter(Outcome::met).count(), median(sorted), percentile90(sorted));
	}

	private static Double median(long[] sorted) {
		if (sorted.length == 0) {
			return null;
		}
		int mid = sorted.length / 2;
		return hours(sorted.length % 2 == 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2);
	}

	/** The time nine in ten finished within: the smallest value with at least 90% at or below it. */
	private static Double percentile90(long[] sorted) {
		return sorted.length == 0 ? null : hours(sorted[(int) Math.ceil(sorted.length * 0.9) - 1]);
	}

	private static double hours(long seconds) {
		return Math.round(seconds / 36.0) / 100.0;
	}
}
