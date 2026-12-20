package com.supportpulse.teams;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.supportpulse.IntegrationTest;

import jakarta.servlet.http.Cookie;

class AssignmentTest extends IntegrationTest {

	Cookie admin;
	Cookie lead;
	Cookie agent;
	Cookie second;
	String care;
	String tech;

	@BeforeEach
	void setUp() throws Exception {
		admin = register("Acme Support", "Ada Admin", "ada@example.test");
		lead = addMember(admin, "Lee Lead", "lee@example.test", "TEAM_LEAD");
		agent = addMember(admin, "Aga Agent", "aga@example.test", "AGENT");
		second = addMember(admin, "Sam Second", "sam@example.test", "AGENT");
		care = json(postAs(admin, "/api/v1/teams", "{\"name\": \"Customer Care\"}").andReturn(), "$.id");
		tech = json(postAs(admin, "/api/v1/teams", "{\"name\": \"Technical Support\"}").andReturn(), "$.id");
		putAs(admin, "/api/v1/teams/" + care + "/members",
				"{\"userIds\": [\"%s\", \"%s\", \"%s\"]}".formatted(user("lee"), user("aga"), user("sam")))
			.andExpect(status().isOk());
		putAs(admin, "/api/v1/teams/" + tech + "/members", "{\"userIds\": [\"%s\"]}".formatted(user("sam")))
			.andExpect(status().isOk());
	}

	String user(String name) {
		return jdbc.sql("SELECT id FROM app_user WHERE email = :e").param("e", name + "@example.test").query(String.class).single();
	}

	String create(String team) throws Exception {
		return json(postAs(admin, "/api/v1/tickets", """
				{"subject": "Card declined", "description": "My card was declined.", "requesterName": "Rosa Diaz",
				 "requesterEmail": "rosa@lakeside.example", "teamId": "%s", "idempotencyKey": "%s"}
				""".formatted(team, UUID.randomUUID())).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	String assignee(String ticket) {
		return jdbc.sql("SELECT u.email FROM ticket t LEFT JOIN app_user u ON u.id = t.assignee_id WHERE t.id = :id")
			.param("id", UUID.fromString(ticket)).query(String.class).optional().orElse(null);
	}

	@Test
	void manualTeamsLeaveTicketsUnassigned() throws Exception {
		getAs(lead, "/api/v1/teams/" + care).andExpect(jsonPath("$.assignmentMode").value("MANUAL"));
		assertThat(assignee(create(care))).isNull();
	}

	@Test
	void roundRobinGivesEachAvailablePersonATurnAndSkipsPeopleAway() throws Exception {
		putAs(agent, "/api/v1/teams/" + care + "/assignment", "{\"mode\": \"ROUND_ROBIN\"}").andExpect(status().isForbidden());
		putAs(lead, "/api/v1/teams/" + care + "/assignment", "{\"mode\": \"SOMETIMES\"}").andExpect(status().isBadRequest());
		putAs(lead, "/api/v1/teams/" + care + "/assignment", "{\"mode\": \"ROUND_ROBIN\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.assignmentMode").value("ROUND_ROBIN"));
		List<String> who = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			who.add(assignee(create(care)));
		}
		// Three people, each twice, in the same order both rounds.
		assertThat(who.subList(0, 3)).containsExactlyInAnyOrder("lee@example.test", "aga@example.test", "sam@example.test");
		assertThat(who.subList(3, 6)).isEqualTo(who.subList(0, 3));

		// Aga goes away: new tickets pass her by; hers stay hers.
		putAs(agent, "/api/v1/me/availability", "{\"away\": true}").andExpect(status().isOk())
			.andExpect(jsonPath("$.away").value(true));
		for (int i = 0; i < 4; i++) {
			assertThat(assignee(create(care))).isNotEqualTo("aga@example.test");
		}
		assertThat(jdbc.sql("SELECT count(*) FROM ticket t JOIN app_user u ON u.id = t.assignee_id WHERE u.email = 'aga@example.test'")
			.query(Integer.class).single()).isEqualTo(2);
		getAs(lead, "/api/v1/tickets?queue=AWAY").andExpect(jsonPath("$.totalItems").value(2));
		getAs(lead, "/api/v1/tickets/queues").andExpect(jsonPath("$.away").value(2));
		getAs(lead, "/api/v1/teams/" + care).andExpect(jsonPath("$.members[?(@.fullName == 'Aga Agent')].away").exists());

		// The history and the audit log say the rule did it.
		String ticket = create(care);
		getAs(lead, "/api/v1/tickets/" + ticket)
			.andExpect(jsonPath("$.status").value("OPEN"))
			.andExpect(jsonPath("$.events[1].kind").value("ASSIGNEE"))
			.andExpect(jsonPath("$.events[1].actor").doesNotExist());
		assertThat(jdbc.sql("SELECT count(*) FROM audit_event WHERE action = 'ticket.assigned' AND details->>'rule' = 'round robin'")
			.query(Integer.class).single()).isEqualTo(11);
		assertThat(jdbc.sql("SELECT count(*) FROM notification WHERE kind = 'ASSIGNED'").query(Integer.class).single())
			.isEqualTo(11);
	}

	@Test
	void fewestOpenPicksTheLightestLoad() throws Exception {
		putAs(admin, "/api/v1/teams/" + care + "/assignment", "{\"mode\": \"FEWEST_OPEN\"}").andExpect(status().isOk());
		// Sam already has two open tickets in another team; Lee has one.
		putAs(admin, "/api/v1/teams/" + tech + "/assignment", "{\"mode\": \"ROUND_ROBIN\"}");
		create(tech);
		create(tech);
		jdbc.sql("UPDATE team SET assignment_mode = 'MANUAL' WHERE id = :id").param("id", UUID.fromString(tech)).update();
		String forLee = create(tech);
		String version = json(getAs(admin, "/api/v1/tickets/" + forLee).andReturn(), "$.version");
		patchAs(admin, "/api/v1/tickets/" + forLee, "{\"teamId\": \"%s\", \"version\": %s}".formatted(care, version));
		// Moving an unassigned ticket into Care applies Care's rule: Lee and Aga had none, so one of them.
		assertThat(assignee(forLee)).isIn("lee@example.test", "aga@example.test");
		String next = create(care);
		assertThat(assignee(next)).isIn("lee@example.test", "aga@example.test").isNotEqualTo(assignee(forLee));
		// Now Lee and Aga have one each and Sam two: the next goes to Lee or Aga again.
		assertThat(assignee(create(care))).isNotEqualTo("sam@example.test");
	}

	@Test
	void availabilityIsSetByThePersonOrTheirLead() throws Exception {
		String aga = user("aga");
		putAs(second, "/api/v1/staff/" + aga + "/availability", "{\"away\": true}").andExpect(status().isForbidden());
		putAs(lead, "/api/v1/staff/" + aga + "/availability", "{\"away\": true}").andExpect(status().isOk())
			.andExpect(jsonPath("$.away").value(true));
		getAs(agent, "/api/v1/me/availability").andExpect(jsonPath("$.away").value(true));
		getAs(admin, "/api/v1/staff").andExpect(jsonPath("$[?(@.fullName == 'Aga Agent')].away").exists());
		putAs(agent, "/api/v1/me/availability", "{\"away\": false}").andExpect(status().isOk())
			.andExpect(jsonPath("$.away").value(false));
		assertThat(jdbc.sql("SELECT count(*) FROM audit_event WHERE action = 'member.availability_changed'")
			.query(Integer.class).single()).isEqualTo(2);
	}
}
