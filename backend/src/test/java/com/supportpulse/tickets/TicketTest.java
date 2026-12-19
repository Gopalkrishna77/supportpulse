package com.supportpulse.tickets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.supportpulse.IntegrationTest;

import jakarta.servlet.http.Cookie;

class TicketTest extends IntegrationTest {

	@Autowired
	TicketService service;

	Cookie admin;
	Cookie lead;
	Cookie agent;
	Cookie otherAgent;
	Cookie analyst;
	String care;
	String tech;
	String billing;

	@BeforeEach
	void setUp() throws Exception {
		admin = register("Acme Support", "Ada Admin", "ada@example.test");
		lead = addMember(admin, "Lee Lead", "lee@example.test", "TEAM_LEAD");
		agent = addMember(admin, "Aga Agent", "aga@example.test", "AGENT");
		otherAgent = addMember(admin, "Tom Tech", "tom@example.test", "AGENT");
		analyst = addMember(admin, "Ana Lyst", "ana@example.test", "ANALYST");
		care = json(postAs(admin, "/api/v1/teams", "{\"name\": \"Customer Care\"}").andExpect(status().isCreated()).andReturn(), "$.id");
		tech = json(postAs(admin, "/api/v1/teams", "{\"name\": \"Technical Support\"}").andReturn(), "$.id");
		putAs(admin, "/api/v1/teams/" + care + "/members", "{\"userIds\": [\"%s\", \"%s\"]}".formatted(user("lee"), user("aga")))
			.andExpect(status().isOk());
		putAs(admin, "/api/v1/teams/" + tech + "/members", "{\"userIds\": [\"%s\"]}".formatted(user("tom")))
			.andExpect(status().isOk());
		billing = json(postAs(admin, "/api/v1/categories", "{\"name\": \"Billing\", \"teamId\": \"%s\"}".formatted(care))
			.andExpect(status().isCreated()).andReturn(), "$.id");
	}

	String user(String name) {
		return jdbc.sql("SELECT id FROM app_user WHERE email = :e").param("e", name + "@example.test").query(String.class).single();
	}

	String create(Cookie who, String extra) throws Exception {
		return json(postAs(who, "/api/v1/tickets", """
				{"subject": "Card declined", "description": "My card was declined when upgrading.",
				 "requesterName": "Rosa Diaz", "requesterEmail": "rosa@lakeside.example", "categoryId": "%s",
				 "idempotencyKey": "%s" %s}
				""".formatted(billing, UUID.randomUUID(), extra)).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	int version(String id) throws Exception {
		return Integer.parseInt(json(getAs(admin, "/api/v1/tickets/" + id).andReturn(), "$.version"));
	}

	@Test
	void aTicketIsNumberedRoutedByCategoryAndCreatedOnce() throws Exception {
		postAs(agent, "/api/v1/companies", "{\"name\": \"Lakeside Yoga\", \"emailDomain\": \"lakeside.example\"}")
			.andExpect(status().isCreated());
		String key = UUID.randomUUID().toString();
		String body = """
				{"subject": "Card declined", "description": "My card was declined.", "requesterName": "Rosa Diaz",
				 "requesterEmail": "Rosa@Lakeside.example", "categoryId": "%s", "tags": ["Billing Issue", "card"],
				 "idempotencyKey": "%s"}
				""".formatted(billing, key);
		String id = json(postAs(agent, "/api/v1/tickets", body).andExpect(status().isCreated())
			.andExpect(jsonPath("$.number").value("T-1001"))
			.andExpect(jsonPath("$.status").value("NEW"))
			.andExpect(jsonPath("$.priority").value("NORMAL"))
			.andExpect(jsonPath("$.team.name").value("Customer Care"))
			.andExpect(jsonPath("$.requester.email").value("rosa@lakeside.example"))
			// The contact's email domain belongs to Lakeside Yoga.
			.andExpect(jsonPath("$.requester.companyName").value("Lakeside Yoga"))
			.andExpect(jsonPath("$.tags", contains("billing-issue", "card")))
			.andExpect(jsonPath("$.events[0].kind").value("CREATED"))
			.andReturn(), "$.id");
		// Sending the same request again returns the same ticket.
		postAs(agent, "/api/v1/tickets", body).andExpect(jsonPath("$.id").value(id));
		assertThat(jdbc.sql("SELECT count(*) FROM ticket").query(Integer.class).single()).isEqualTo(1);
		// A second ticket from the same person reuses the contact and takes the next number.
		String second = create(agent, "");
		getAs(agent, "/api/v1/tickets/" + second).andExpect(jsonPath("$.number").value("T-1002"))
			.andExpect(jsonPath("$.otherTickets[0].number").value("T-1001"));
		assertThat(jdbc.sql("SELECT count(*) FROM contact").query(Integer.class).single()).isEqualTo(1);

		postAs(agent, "/api/v1/tickets", """
				{"subject": "x", "description": "y", "idempotencyKey": "%s"}
				""".formatted(UUID.randomUUID())).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("requester_required"));
		postAs(agent, "/api/v1/tickets", """
				{"subject": "x", "description": "y", "requesterId": "%s", "tags": ["no spaces!"], "idempotencyKey": "%s"}
				""".formatted(json(getAs(agent, "/api/v1/tickets/" + id).andReturn(), "$.requester.id"), UUID.randomUUID()))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("bad_tag"));
		postAs(analyst, "/api/v1/tickets", body).andExpect(status().isForbidden());
	}

	@Test
	void agentsTakeAndHandBackWhileLeadsAssignAnyoneInTheTeam() throws Exception {
		String id = create(admin, "");
		// Tom isn't in Customer Care.
		postAs(otherAgent, "/api/v1/tickets/" + id + "/assignments", "{\"version\": %d, \"assigneeId\": \"%s\"}".formatted(version(id), user("tom")))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("not_in_team"));
		// An agent can't assign someone else.
		postAs(agent, "/api/v1/tickets/" + id + "/assignments", "{\"version\": %d, \"assigneeId\": \"%s\"}".formatted(version(id), user("lee")))
			.andExpect(status().isForbidden());
		// Taking a new ticket opens it.
		postAs(agent, "/api/v1/tickets/" + id + "/assignments", "{\"version\": %d, \"assigneeId\": \"%s\"}".formatted(version(id), user("aga")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.assignee.name").value("Aga Agent"))
			.andExpect(jsonPath("$.status").value("OPEN"))
			.andExpect(jsonPath("$.canHandBack").value(true));
		getAs(admin, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("ticket.assigned"))
			.andExpect(jsonPath("$.items[0].details.to").value("Aga Agent"));
		// Moving it to a team its assignee isn't in is refused.
		patchAs(lead, "/api/v1/tickets/" + id, "{\"version\": %d, \"teamId\": \"%s\"}".formatted(version(id), tech))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("assignee_not_in_team"));
		postAs(agent, "/api/v1/tickets/" + id + "/assignments", "{\"version\": %d, \"assigneeId\": null}".formatted(version(id)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.assignee").isEmpty());
		postAs(lead, "/api/v1/tickets/" + id + "/assignments", "{\"version\": %d, \"assigneeId\": \"%s\"}".formatted(version(id), user("lee")))
			.andExpect(status().isOk());
		getAs(admin, "/api/v1/tickets/" + id).andExpect(jsonPath("$.events[?(@.kind == 'ASSIGNEE')].to",
				contains("Aga Agent", null, "Lee Lead")));
		postAs(analyst, "/api/v1/tickets/" + id + "/assignments", "{\"version\": %d, \"assigneeId\": null}".formatted(version(id)))
			.andExpect(status().isForbidden());
		// Nobody leaves a team while tickets in it are still assigned to them.
		putAs(admin, "/api/v1/teams/" + care + "/members", "{\"userIds\": [\"%s\"]}".formatted(user("aga")))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("has_open_tickets"));
	}

	@Test
	void statusesFollowTheAllowedStepsAndClosedTicketsStayClosed() throws Exception {
		String id = create(agent, ", \"priority\": \"HIGH\"");
		patchAs(agent, "/api/v1/tickets/" + id, "{\"version\": %d, \"status\": \"CLOSED\"}".formatted(version(id)))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("bad_status"));
		int v = version(id);
		patchAs(agent, "/api/v1/tickets/" + id, "{\"version\": %d, \"status\": \"ESCALATED\", \"priority\": \"URGENT\"}".formatted(v))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ESCALATED"))
			.andExpect(jsonPath("$.priority").value("URGENT"));
		getAs(admin, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("ticket.escalated"));
		// The version sent with the change is now out of date.
		patchAs(lead, "/api/v1/tickets/" + id, "{\"version\": %d, \"priority\": \"LOW\"}".formatted(v))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("stale"));
		patchAs(agent, "/api/v1/tickets/" + id, "{\"version\": %d, \"status\": \"RESOLVED\"}".formatted(version(id)))
			.andExpect(jsonPath("$.resolvedAt").isNotEmpty())
			.andExpect(jsonPath("$.nextStatuses", contains("OPEN", "CLOSED")));
		patchAs(agent, "/api/v1/tickets/" + id, "{\"version\": %d, \"status\": \"OPEN\"}".formatted(version(id)))
			.andExpect(jsonPath("$.resolvedAt").isEmpty());
		patchAs(agent, "/api/v1/tickets/" + id, "{\"version\": %d, \"status\": \"RESOLVED\"}".formatted(version(id)));

		// Resolved for more than 5 days: closed by the system.
		jdbc.sql("UPDATE ticket SET resolved_at = now() - interval '6 days' WHERE id = :id").param("id", UUID.fromString(id)).update();
		assertThat(service.closeStaleResolved()).isEqualTo(1);
		getAs(agent, "/api/v1/tickets/" + id).andExpect(jsonPath("$.status").value("CLOSED"))
			.andExpect(jsonPath("$.canWork").value(false))
			.andExpect(jsonPath("$.events[-1:].actor").value(org.hamcrest.Matchers.contains((Object) null)));
		patchAs(lead, "/api/v1/tickets/" + id, "{\"version\": %d, \"priority\": \"LOW\"}".formatted(version(id)))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("closed"));
		// History can't be rewritten.
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.sql("DELETE FROM ticket_event").update())
			.hasMessageContaining("cannot be changed or deleted");
	}

	@Test
	void queuesCountWhatEachPersonShouldSee() throws Exception {
		String mine = create(agent, ", \"assigneeId\": \"%s\"".formatted(user("aga")));
		create(agent, "");
		String techTicket = json(postAs(admin, "/api/v1/tickets", """
				{"subject": "API error 500", "description": "The calendar sync fails.", "requesterName": "Kim Park",
				 "requesterEmail": "kim@northshore.example", "teamId": "%s", "priority": "URGENT",
				 "tags": ["api"], "idempotencyKey": "%s"}
				""".formatted(tech, UUID.randomUUID())).andReturn(), "$.id");

		getAs(agent, "/api/v1/tickets/queues").andExpect(jsonPath("$.mine").value(1))
			.andExpect(jsonPath("$.unassigned").value(1))
			.andExpect(jsonPath("$.myTeams").value(2))
			.andExpect(jsonPath("$.open").value(3));
		getAs(otherAgent, "/api/v1/tickets?queue=UNASSIGNED").andExpect(jsonPath("$.totalItems").value(1))
			.andExpect(jsonPath("$.items[0].id").value(techTicket));
		getAs(admin, "/api/v1/tickets?queue=OPEN&sort=PRIORITY").andExpect(jsonPath("$.items[0].priority").value("URGENT"));
		getAs(admin, "/api/v1/tickets?queue=ALL&tag=api").andExpect(jsonPath("$.totalItems").value(1));
		getAs(admin, "/api/v1/tickets?queue=ALL&q=northshore").andExpect(jsonPath("$.totalItems").value(1));
		getAs(admin, "/api/v1/tickets?queue=ALL&assignee=" + user("aga")).andExpect(jsonPath("$.items[0].id").value(mine));
		getAs(analyst, "/api/v1/tickets?queue=ALL").andExpect(jsonPath("$.totalItems").value(3));
		getAs(admin, "/api/v1/tickets?queue=NOPE").andExpect(status().isBadRequest());
	}

	@Test
	void otherOrganisationsAndCustomersSeeNothing() throws Exception {
		String id = create(agent, "");
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/tickets/" + id).andExpect(status().isNotFound());
		getAs(rival, "/api/v1/tickets?queue=ALL").andExpect(jsonPath("$.totalItems").value(0));
		patchAs(rival, "/api/v1/tickets/" + id, "{\"version\": 0, \"priority\": \"LOW\"}").andExpect(status().isNotFound());
		// A rival can't route a ticket to our team or category.
		postAs(rival, "/api/v1/tickets", """
				{"subject": "x", "description": "y", "requesterName": "A", "requesterEmail": "a@x.example",
				 "teamId": "%s", "idempotencyKey": "%s"}
				""".formatted(care, UUID.randomUUID())).andExpect(status().isBadRequest());

		// A customer account (portal only) can't read any staff list.
		Cookie customer = addMember(admin, "Cus Tomer", "cus@example.test", "ANALYST");
		jdbc.sql("UPDATE membership SET role = 'CUSTOMER' WHERE user_id = (SELECT id FROM app_user WHERE email = 'cus@example.test')")
			.update();
		for (String path : new String[] { "/api/v1/tickets?queue=ALL", "/api/v1/tickets/" + id, "/api/v1/tickets/queues",
				"/api/v1/companies", "/api/v1/contacts", "/api/v1/teams", "/api/v1/staff", "/api/v1/categories",
				"/api/v1/tags" }) {
			getAs(customer, path).andExpect(status().isForbidden());
		}
	}
}
