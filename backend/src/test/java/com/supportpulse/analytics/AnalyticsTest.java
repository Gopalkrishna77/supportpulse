package com.supportpulse.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.supportpulse.IntegrationTest;
import com.supportpulse.analytics.AnalyticsService.Report;
import com.supportpulse.analytics.AnalyticsService.Timing;
import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.Role;
import com.supportpulse.shared.Csv;
import com.supportpulse.sla.SlaOutcomes.Outcome;
import com.supportpulse.sla.SlaService;

import jakarta.servlet.http.Cookie;

/** Every figure against numbers worked out by hand. "Now" is Wednesday 2 December 2026, 12:00 in London. */
class AnalyticsTest extends IntegrationTest {

	static final Instant NOW = Instant.parse("2026-12-02T12:00:00Z");

	@Autowired
	AnalyticsService analytics;

	@Autowired
	SlaService sla;

	Cookie admin;
	Cookie agent;
	UUID orgId;
	UUID care;
	UUID tech;
	UUID contact;
	UUID billing;
	int next = 1;

	@BeforeEach
	void setUp() throws Exception {
		admin = register("Acme Support", "Ada Admin", "ada@example.test");
		agent = addMember(admin, "Aga Agent", "aga@example.test", "AGENT");
		care = UUID.fromString(json(postAs(admin, "/api/v1/teams", "{\"name\": \"Customer Care\"}").andReturn(), "$.id"));
		tech = UUID.fromString(json(postAs(admin, "/api/v1/teams", "{\"name\": \"Technical Support\"}").andReturn(), "$.id"));
		putAs(admin, "/api/v1/teams/" + care + "/members", "{\"userIds\": [\"%s\"]}".formatted(user("aga")));
		billing = UUID.fromString(json(postAs(admin, "/api/v1/categories", "{\"name\": \"=Billing\"}").andReturn(), "$.id"));
		contact = UUID.fromString(json(postAs(admin, "/api/v1/contacts",
				"{\"fullName\": \"Rosa Diaz\", \"email\": \"rosa@lakeside.example\"}").andReturn(), "$.id"));
		orgId = jdbc.sql("SELECT id FROM organization").query(UUID.class).single();
		jdbc.sql("UPDATE organization SET time_zone = 'Europe/London'").update();
		String calendar = json(postAs(admin, "/api/v1/calendars", """
				{"name": "Office", "timeZone": "Europe/London", "holidays": [],
				 "days": [{"weekday": 1, "opens": 480, "closes": 1080}, {"weekday": 2, "opens": 480, "closes": 1080},
				          {"weekday": 3, "opens": 480, "closes": 1080}, {"weekday": 4, "opens": 480, "closes": 1080},
				          {"weekday": 5, "opens": 480, "closes": 1080}]}
				""").andExpect(status().isCreated()).andReturn(), "$.id");
		putAs(admin, "/api/v1/teams/" + care + "/calendar", "{\"calendarId\": \"%s\"}".formatted(calendar));
	}

	UUID user(String name) {
		return jdbc.sql("SELECT id FROM app_user WHERE email = :e").param("e", name + "@example.test").query(UUID.class).single();
	}

	CurrentMember member(String name, Role role) {
		return new CurrentMember(user(name), name, name + "@example.test", orgId, "Acme Support", UUID.randomUUID(), role, null);
	}

	static Timestamp ts(String at) {
		return at == null ? null : Timestamp.from(Instant.parse(at));
	}

	/** A ticket with its history; times are UTC, which is London time in winter. */
	UUID ticket(UUID team, UUID category, String created, String replied, String resolved) {
		UUID id = UUID.randomUUID();
		String status = resolved != null ? "RESOLVED" : replied != null ? "OPEN" : "NEW";
		jdbc.sql("""
				INSERT INTO ticket (id, organization_id, number, subject, description, status, priority, channel, requester_id,
				                    category_id, team_id, idempotency_key, created_at, updated_at, resolved_at, first_responded_at)
				VALUES (:id, :org, :number, 'x', 'x', :status, 'NORMAL', 'EMAIL', :contact, :category, :team, :key, :created,
				        :created, :resolved, :replied)
				""")
			.param("id", id).param("org", orgId).param("number", "T-" + (next++)).param("status", status)
			.param("contact", contact).param("category", category).param("team", team).param("key", id.toString())
			.param("created", ts(created)).param("resolved", ts(resolved)).param("replied", ts(replied)).update();
		timer(id, "FIRST_RESPONSE", 480, created, replied);
		timer(id, "RESOLUTION", 2400, created, resolved);
		if (resolved != null) {
			event(id, "OPEN", "RESOLVED", resolved);
		}
		return id;
	}

	void timer(UUID ticket, String kind, int minutes, String from, String to) {
		jdbc.sql("""
				INSERT INTO sla_timer (id, organization_id, ticket_id, kind, target_minutes, started_at, stopped_at)
				VALUES (gen_random_uuid(), :org, :ticket, :kind, :minutes, :from, :to)
				""").param("org", orgId).param("ticket", ticket).param("kind", kind).param("minutes", minutes)
			.param("from", ts(from)).param("to", ts(to)).update();
	}

	void event(UUID ticket, String from, String to, String at) {
		jdbc.sql("""
				INSERT INTO ticket_event (organization_id, ticket_id, kind, from_value, to_value, created_at)
				VALUES (:org, :ticket, 'STATUS', :from, :to, :at)
				""").param("org", orgId).param("ticket", ticket).param("from", from).param("to", to).param("at", ts(at)).update();
	}

	@Test
	void figuresMatchTheHandCount() {
		// Week of 9 November. Friday 16:00 to Monday 09:00 is 3 business hours; resolved Monday 12:00: 6 hours.
		UUID a = ticket(care, billing, "2026-11-13T16:00:00Z", "2026-11-16T09:00:00Z", "2026-11-16T12:00:00Z");
		// Week of 16 November: first reply 9 hours (an hour late); resolved after 10.
		ticket(care, billing, "2026-11-17T08:00:00Z", "2026-11-17T17:00:00Z", "2026-11-17T18:00:00Z");
		// Resolved, reopened the next week, resolved again. The resolved spell is a pause.
		UUID c = ticket(care, null, "2026-11-18T08:00:00Z", "2026-11-18T09:00:00Z", "2026-11-24T10:00:00Z");
		event(c, "OPEN", "RESOLVED", "2026-11-18T12:00:00Z");
		event(c, "RESOLVED", "OPEN", "2026-11-24T08:00:00Z");
		jdbc.sql("""
				INSERT INTO sla_pause (id, organization_id, timer_id, reason, started_at, ended_at)
				SELECT gen_random_uuid(), organization_id, id, 'RESOLVED', :from, :to FROM sla_timer
				WHERE ticket_id = :id AND kind = 'RESOLUTION'
				""").param("from", ts("2026-11-18T12:00:00Z")).param("to", ts("2026-11-24T08:00:00Z")).param("id", c).update();
		// Still open, in another team; and one before the period that is still open too.
		ticket(tech, null, "2026-11-30T10:00:00Z", null, null);
		ticket(care, null, "2026-10-01T10:00:00Z", "2026-10-01T11:00:00Z", null);
		// A merged duplicate counts nowhere.
		UUID duplicate = ticket(care, billing, "2026-11-13T16:00:00Z", null, "2026-11-13T17:00:00Z");
		jdbc.sql("UPDATE ticket SET merged_into_id = :a, status = 'CLOSED', closed_at = now() WHERE id = :d").param("a", a).param("d", duplicate).update();
		jdbc.sql("INSERT INTO satisfaction (ticket_id, organization_id, contact_id, score, created_at) VALUES (:t, :o, :c, 'GOOD', :at)")
			.param("t", a).param("o", orgId).param("c", contact).param("at", ts("2026-11-17T09:00:00Z")).update();

		Report r = analytics.report(member("ada", Role.ADMIN), 4, null, NOW);
		assertThat(r.byWeek()).extracting(w -> w.start().toString())
			.containsExactly("2026-11-09", "2026-11-16", "2026-11-23", "2026-11-30");
		assertThat(r.byWeek()).extracting(w -> w.partial()).containsExactly(false, false, false, true);
		assertThat(r.byWeek()).extracting(w -> w.created()).containsExactly(1L, 2L, 0L, 1L);
		// C counts where it was last resolved.
		assertThat(r.byWeek()).extracting(w -> w.resolved()).containsExactly(0L, 2L, 1L, 0L);
		// October's is always open. End of week 1: + A. Week 2: C is resolved for now. Week 3: none. Now: + tech's.
		assertThat(r.byWeek()).extracting(w -> w.backlog()).containsExactly(2L, 1L, 1L, 2L);

		assertThat(r.totals().created()).isEqualTo(4);
		assertThat(r.totals().resolved()).isEqualTo(3);
		assertThat(r.totals().backlogNow()).isEqualTo(2);
		// First replies: 1, 3 and 9 hours, against 8.
		assertThat(r.totals().firstResponse()).isEqualTo(new Timing(3, 2, 3.0, 9.0));
		// Resolutions: A 6, B 10, C 4 + 2 = 6 hours, against 40.
		assertThat(r.totals().resolution()).isEqualTo(new Timing(3, 3, 6.0, 10.0));
		assertThat(r.totals().reopened().resolved()).isEqualTo(3);
		assertThat(r.totals().reopened().reopened()).isEqualTo(1);
		assertThat(r.totals().ratings().good()).isEqualTo(1);
		assertThat(r.categories()).extracting(k -> k.name() + " " + k.created() + " " + k.medianResolutionHours())
			.containsExactly("=Billing 2 8.0", "No category 2 6.0");

		// The ticket page says the same.
		var shown = sla.timers(orgId, c, NOW).stream().filter(t -> t.kind().equals("RESOLUTION")).findFirst().orElseThrow();
		assertThat(shown.elapsedSeconds()).isEqualTo(6 * 3600);

		// One team, and an agent, who sees only their own.
		assertThat(analytics.report(member("ada", Role.ADMIN), 4, tech, NOW).totals().created()).isEqualTo(1);
		Report own = analytics.report(member("aga", Role.AGENT), 4, null, NOW);
		assertThat(own.totals().created()).isEqualTo(3);
		assertThat(own.teams()).extracting(t -> t.name()).containsExactly("Customer Care");
		assertThat(own.ownTeamsOnly()).isTrue();
	}

	@Test
	void weeksStartOnMondayInTheOrganisationsTimeZone() {
		jdbc.sql("UPDATE organization SET time_zone = 'America/Toronto'").update();
		// Monday 02:00 UTC is still Sunday evening in Toronto.
		ticket(tech, null, "2026-11-23T02:00:00Z", null, null);
		Report r = analytics.report(member("ada", Role.ADMIN), 4, null, NOW);
		assertThat(r.byWeek()).filteredOn(w -> w.created() == 1).extracting(w -> w.start())
			.containsExactly(LocalDate.parse("2026-11-16"));
	}

	@Test
	void accessAndExports() throws Exception {
		getAs(agent, "/api/v1/analytics").andExpect(status().isOk()).andExpect(jsonPath("$.byWeek.length()").value(12))
			.andExpect(jsonPath("$.totals.firstResponse.medianHours").doesNotExist());
		getAs(agent, "/api/v1/analytics?team=" + tech).andExpect(status().isNotFound());
		getAs(agent, "/api/v1/analytics/tickets.csv?team=" + tech).andExpect(status().isNotFound());
		getAs(admin, "/api/v1/analytics?weeks=9999").andExpect(status().isBadRequest());
		Cookie lonely = addMember(admin, "New Agent", "new@example.test", "AGENT");
		ticket(tech, billing, Instant.now().minusSeconds(7200).toString(), null, null);
		// An agent on no team sees nothing, rather than everything.
		getAs(lonely, "/api/v1/analytics").andExpect(jsonPath("$.totals.created").value(0))
			.andExpect(jsonPath("$.totals.backlogNow").value(0));
		Cookie other = register("Other Ltd", "Otto Other", "otto@example.test");
		getAs(other, "/api/v1/analytics").andExpect(jsonPath("$.totals.created").value(0));
		getAs(other, "/api/v1/analytics?team=" + tech).andExpect(status().isNotFound());

		String csv = getAs(admin, "/api/v1/analytics/tickets.csv?weeks=4").andExpect(status().isOk()).andReturn().getResponse()
			.getContentAsString(StandardCharsets.UTF_8);
		assertThat(csv.lines()).hasSize(2);
		// The category's name can't run as a formula, and no customer is named.
		assertThat(csv).contains(",'=Billing,").doesNotContain("Rosa").doesNotContain("rosa@");
		assertThat(getAs(admin, "/api/v1/analytics/weeks.csv?weeks=4").andReturn().getResponse()
			.getContentAsString(StandardCharsets.UTF_8).lines()).hasSize(5);
		assertThat(jdbc.sql("SELECT count(*) FROM audit_event WHERE action = 'analytics.exported'").query(Integer.class).single())
			.isEqualTo(2);
	}

	@Test
	void smallCalculations() {
		assertThat(AnalyticsService.timing(List.of(), "RESOLUTION")).isEqualTo(new Timing(0, 0, null, null));
		List<Outcome> ten = java.util.stream.LongStream.rangeClosed(1, 10)
			.mapToObj(h -> new Outcome(UUID.randomUUID(), "RESOLUTION", NOW, h * 3600, 8 * 3600)).toList();
		// Ten values: the median is between the 5th and 6th; nine in ten are within the 9th.
		assertThat(AnalyticsService.timing(ten, "RESOLUTION")).isEqualTo(new Timing(10, 8, 5.5, 9.0));
		assertThat(new Csv().row("a,b", "say \"hi\"", -1.50, null, "-1+1").toString())
			.isEqualTo("\uFEFF\"a,b\",\"say \"\"hi\"\"\",-1.5,,'-1+1\r\n");
	}
}
