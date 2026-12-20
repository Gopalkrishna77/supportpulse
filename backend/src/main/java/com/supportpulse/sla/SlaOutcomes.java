package com.supportpulse.sla;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.supportpulse.sla.BusinessTime.Calendar;

/**
 * How finished timers turned out, for analytics. Uses the same arithmetic as the ticket page:
 * business time in the team's calendar, without pauses.
 */
@Component
public class SlaOutcomes {

	public record Outcome(UUID ticketId, String kind, Instant stoppedAt, long elapsedSeconds, long targetSeconds) {

		public boolean met() {
			return elapsedSeconds <= targetSeconds;
		}
	}

	private record Row(UUID id, UUID ticketId, UUID calendarId, String kind, int targetMinutes, Instant startedAt,
			Instant stoppedAt) {
	}

	private final JdbcClient jdbc;
	private final SlaService sla;

	SlaOutcomes(JdbcClient jdbc, SlaService sla) {
		this.jdbc = jdbc;
		this.sla = sla;
	}

	/**
	 * Timers that stopped from {@code from} until {@code to}, without merged duplicates. A null
	 * {@code teams} means every ticket, including those without a team.
	 */
	public List<Outcome> stopped(UUID organizationId, Collection<UUID> teams, Instant from, Instant to) {
		String where = """
				 FROM sla_timer s JOIN ticket t ON t.id = s.ticket_id LEFT JOIN team g ON g.id = t.team_id
				WHERE s.organization_id = :org AND s.stopped_at >= :from AND s.stopped_at < :to AND t.merged_into_id IS NULL
				""" + (teams == null ? "" : " AND t.team_id IN (:teams)");
		Map<String, Object> params = new HashMap<>();
		params.put("org", organizationId);
		params.put("from", Timestamp.from(from));
		params.put("to", Timestamp.from(to));
		if (teams != null) {
			if (teams.isEmpty()) {
				return List.of();
			}
			params.put("teams", teams);
		}
		Map<UUID, List<Instant[]>> pauses = new HashMap<>();
		jdbc.sql("SELECT p.timer_id, p.started_at, p.ended_at FROM sla_pause p WHERE p.timer_id IN (SELECT s.id" + where + ")")
			.params(params)
			.query((rs, n) -> pauses.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
				.add(new Instant[] { rs.getTimestamp(2).toInstant(),
						rs.getTimestamp(3) == null ? null : rs.getTimestamp(3).toInstant() }))
			.list();
		Map<Object, Calendar> calendars = new HashMap<>();
		return jdbc.sql("SELECT s.id, s.ticket_id, g.calendar_id, s.kind, s.target_minutes, s.started_at, s.stopped_at" + where)
			.params(params)
			.query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
					rs.getString(4), rs.getInt(5), rs.getTimestamp(6).toInstant(), rs.getTimestamp(7).toInstant()))
			.list()
			.stream()
			.map(r -> {
				Calendar calendar = r.calendarId() == null
						? calendars.computeIfAbsent("org", k -> sla.aroundTheClock(organizationId))
						: calendars.computeIfAbsent(r.calendarId(), k -> sla.calendar(r.calendarId()));
				return new Outcome(r.ticketId(), r.kind(), r.stoppedAt(),
						elapsed(calendar, r.startedAt(), r.stoppedAt(), pauses.getOrDefault(r.id(), List.of())),
						r.targetMinutes() * 60L);
			})
			.toList();
	}

	static long elapsed(Calendar calendar, Instant start, Instant stop, List<Instant[]> pauses) {
		long seconds = BusinessTime.count(calendar, start, stop).seconds();
		for (Instant[] p : pauses) {
			Instant end = p[1] == null || p[1].isAfter(stop) ? stop : p[1];
			seconds -= BusinessTime.count(calendar, p[0], end).seconds();
		}
		return Math.max(0, seconds);
	}
}
