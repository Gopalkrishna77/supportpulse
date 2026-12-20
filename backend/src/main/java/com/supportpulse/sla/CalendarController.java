package com.supportpulse.sla;

import java.sql.Timestamp;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.Permission;
import com.supportpulse.shared.ApiException;

/**
 * Business calendars: opening hours per weekday and holidays, in one time zone. A team uses one
 * calendar, and its tickets' timers count only inside it. Changing a calendar changes how running
 * timers count from then on, and also how their past is counted, since time is always worked out
 * from the calendar as it is now (see docs/SLA.md).
 */
@RestController
class CalendarController {

	record DayRequest(int weekday, int opens, int closes) {
	}

	record HolidayRequest(@NotNull(message = "Choose the date.") LocalDate day,
			@NotBlank(message = "Name the holiday.") @Size(max = 80, message = "Use 80 characters or fewer.") String name) {
	}

	record CalendarRequest(
			@NotBlank(message = "Enter a name.") @Size(max = 80, message = "Use 80 characters or fewer.") String name,
			@NotBlank(message = "Choose a time zone.") String timeZone, @NotNull @Size(max = 7) List<DayRequest> days,
			@NotNull @Size(max = 200, message = "Use 200 holidays or fewer.") List<@Valid HolidayRequest> holidays) {
	}

	record TeamRef(UUID id, String name) {
	}

	record CalendarView(UUID id, String name, String timeZone, List<DayRequest> days, List<HolidayRequest> holidays,
			List<TeamRef> teams) {
	}

	record Calendars(List<CalendarView> calendars, List<TeamUse> teams, String organizationTimeZone, boolean canEdit) {
	}

	record TeamUse(UUID id, String name, UUID calendarId) {
	}

	record TeamCalendarRequest(UUID calendarId) {
	}

	private final JdbcClient jdbc;
	private final AuditLog audit;

	CalendarController(JdbcClient jdbc, AuditLog audit) {
		this.jdbc = jdbc;
		this.audit = audit;
	}

	@GetMapping("/api/v1/calendars")
	@Transactional(readOnly = true)
	Calendars list(CurrentMember member) {
		member.requireStaff();
		UUID org = member.organizationId();
		List<TeamUse> teams = jdbc.sql("""
				SELECT id, name, calendar_id FROM team WHERE organization_id = :org AND archived_at IS NULL ORDER BY lower(name)
				""").param("org", org)
			.query((rs, n) -> new TeamUse(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class)))
			.list();
		List<CalendarView> calendars = new ArrayList<>();
		for (Map<String, Object> c : jdbc.sql("""
				SELECT id, name, time_zone FROM business_calendar WHERE organization_id = :org ORDER BY lower(name)
				""").param("org", org).query().listOfRows()) {
			calendars.add(view((UUID) c.get("id"), (String) c.get("name"), (String) c.get("time_zone"), teams));
		}
		String zone = jdbc.sql("SELECT time_zone FROM organization WHERE id = :org").param("org", org).query(String.class)
			.single();
		return new Calendars(calendars, teams, zone, member.can(Permission.MANAGE_SUPPORT_SETUP));
	}

	@PostMapping("/api/v1/calendars")
	@ResponseStatus(HttpStatus.CREATED)
	@Transactional
	CalendarView create(CurrentMember member, @Valid @RequestBody CalendarRequest body) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		String zone = check(body);
		UUID id = UUID.randomUUID();
		Timestamp now = Timestamp.from(Instant.now());
		try {
			jdbc.sql("""
					INSERT INTO business_calendar (id, organization_id, name, time_zone, created_at, updated_at)
					VALUES (:id, :org, :name, :zone, :now, :now)
					""").param("id", id).param("org", member.organizationId()).param("name", body.name().strip())
				.param("zone", zone).param("now", now).update();
		}
		catch (DuplicateKeyException ex) {
			throw nameTaken();
		}
		writeDays(member.organizationId(), id, body);
		audit.record(member.organizationId(), member.userId(), "calendar.created", "calendar", id,
				Map.of("name", body.name().strip(), "timeZone", zone));
		return one(member, id);
	}

	@PutMapping("/api/v1/calendars/{id}")
	@Transactional
	CalendarView update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody CalendarRequest body) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		CalendarView before = one(member, id);
		String zone = check(body);
		try {
			jdbc.sql("UPDATE business_calendar SET name = :name, time_zone = :zone, updated_at = :now WHERE id = :id")
				.param("name", body.name().strip())
				.param("zone", zone)
				.param("now", Timestamp.from(Instant.now()))
				.param("id", id)
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw nameTaken();
		}
		jdbc.sql("DELETE FROM calendar_day WHERE calendar_id = :id").param("id", id).update();
		jdbc.sql("DELETE FROM holiday WHERE calendar_id = :id").param("id", id).update();
		writeDays(member.organizationId(), id, body);
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("name", body.name().strip());
		if (!before.name().equals(body.name().strip())) {
			details.put("previousName", before.name());
		}
		details.put("timeZone", zone);
		details.put("holidays", body.holidays().size());
		audit.record(member.organizationId(), member.userId(), "calendar.updated", "calendar", id, details);
		return one(member, id);
	}

	@DeleteMapping("/api/v1/calendars/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void delete(CurrentMember member, @PathVariable UUID id) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		CalendarView before = one(member, id);
		if (!before.teams().isEmpty()) {
			throw ApiException.conflict("calendar_in_use", before.teams().get(0).name()
					+ (before.teams().size() > 1 ? " and other teams use" : " uses")
					+ " this calendar. Give them another one first.");
		}
		// Archived teams may still point at it.
		jdbc.sql("UPDATE team SET calendar_id = NULL WHERE calendar_id = :id").param("id", id).update();
		jdbc.sql("DELETE FROM business_calendar WHERE id = :id").param("id", id).update();
		audit.record(member.organizationId(), member.userId(), "calendar.deleted", "calendar", id,
				Map.of("name", before.name()));
	}

	/** Which calendar a team's timers count in; empty means around the clock. */
	@PutMapping("/api/v1/teams/{id}/calendar")
	@Transactional
	TeamUse setTeamCalendar(CurrentMember member, @PathVariable UUID id, @RequestBody TeamCalendarRequest body) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		Map<String, Object> team = jdbc.sql("""
				SELECT t.name, c.name AS calendar FROM team t LEFT JOIN business_calendar c ON c.id = t.calendar_id
				WHERE t.id = :id AND t.organization_id = :org
				""").param("id", id).param("org", member.organizationId()).query().listOfRows().stream().findFirst()
			.orElseThrow(() -> ApiException.notFound("Team"));
		String calendar = null;
		if (body.calendarId() != null) {
			calendar = jdbc.sql("SELECT name FROM business_calendar WHERE id = :id AND organization_id = :org")
				.param("id", body.calendarId())
				.param("org", member.organizationId())
				.query(String.class)
				.optional()
				.orElseThrow(() -> ApiException.field(HttpStatus.BAD_REQUEST, "unknown_calendar", "calendarId",
						"Choose a calendar from the list."));
		}
		jdbc.sql("UPDATE team SET calendar_id = :cal, updated_at = :now WHERE id = :id")
			.param("cal", body.calendarId())
			.param("now", Timestamp.from(Instant.now()))
			.param("id", id)
			.update();
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("team", team.get("name"));
		details.put("from", team.get("calendar") == null ? "Around the clock" : team.get("calendar"));
		details.put("to", calendar == null ? "Around the clock" : calendar);
		audit.record(member.organizationId(), member.userId(), "team.calendar_changed", "team", id, details);
		return new TeamUse(id, (String) team.get("name"), body.calendarId());
	}

	// ---- Helpers ----

	private String check(CalendarRequest body) {
		String zone = body.timeZone().strip();
		try {
			ZoneId.of(zone);
		}
		catch (DateTimeException ex) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_time_zone", "timeZone", "Choose a time zone from the list.");
		}
		Set<Integer> weekdays = new HashSet<>();
		for (DayRequest d : body.days()) {
			if (d.weekday() < 1 || d.weekday() > 7 || !weekdays.add(d.weekday())) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_days", "days", "Give each weekday once at most.");
			}
			if (d.opens() < 0 || d.closes() > 1440 || d.closes() <= d.opens()) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_hours", "days",
						"Each open day needs a closing time after its opening time.");
			}
		}
		if (body.days().isEmpty()) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "no_days", "days", "Open the calendar on at least one day.");
		}
		Set<LocalDate> days = new HashSet<>();
		for (HolidayRequest h : body.holidays()) {
			if (!days.add(h.day())) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "duplicate_holiday", "holidays",
						"Each date can be listed once. " + h.day() + " is there twice.");
			}
		}
		return zone;
	}

	private void writeDays(UUID org, UUID id, CalendarRequest body) {
		for (DayRequest d : body.days()) {
			jdbc.sql("""
					INSERT INTO calendar_day (organization_id, calendar_id, weekday, opens_minute, closes_minute)
					VALUES (:org, :cal, :weekday, :opens, :closes)
					""").param("org", org).param("cal", id).param("weekday", d.weekday()).param("opens", d.opens())
				.param("closes", d.closes()).update();
		}
		for (HolidayRequest h : body.holidays()) {
			jdbc.sql("""
					INSERT INTO holiday (id, organization_id, calendar_id, day, name) VALUES (:id, :org, :cal, :day, :name)
					""").param("id", UUID.randomUUID()).param("org", org).param("cal", id).param("day", h.day())
				.param("name", h.name().strip()).update();
		}
	}

	private CalendarView one(CurrentMember member, UUID id) {
		Map<String, Object> c = jdbc.sql("""
				SELECT name, time_zone FROM business_calendar WHERE id = :id AND organization_id = :org
				""").param("id", id).param("org", member.organizationId()).query().listOfRows().stream().findFirst()
			.orElseThrow(() -> ApiException.notFound("Calendar"));
		List<TeamUse> teams = jdbc.sql("""
				SELECT id, name, calendar_id FROM team WHERE calendar_id = :id AND archived_at IS NULL ORDER BY lower(name)
				""").param("id", id)
			.query((rs, n) -> new TeamUse(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class)))
			.list();
		return view(id, (String) c.get("name"), (String) c.get("time_zone"), teams);
	}

	private CalendarView view(UUID id, String name, String zone, List<TeamUse> teams) {
		List<DayRequest> days = jdbc.sql("""
				SELECT weekday, opens_minute, closes_minute FROM calendar_day WHERE calendar_id = :id ORDER BY weekday
				""").param("id", id).query((rs, n) -> new DayRequest(rs.getInt(1), rs.getInt(2), rs.getInt(3))).list();
		List<HolidayRequest> holidays = jdbc.sql("SELECT day, name FROM holiday WHERE calendar_id = :id ORDER BY day")
			.param("id", id)
			.query((rs, n) -> new HolidayRequest(rs.getObject(1, LocalDate.class), rs.getString(2)))
			.list();
		List<TeamRef> using = teams.stream().filter(t -> id.equals(t.calendarId())).map(t -> new TeamRef(t.id(), t.name()))
			.toList();
		return new CalendarView(id, name, zone, days, holidays, using);
	}

	private static ApiException nameTaken() {
		return ApiException.field(HttpStatus.CONFLICT, "calendar_exists", "name", "There is already a calendar with this name.");
	}
}
