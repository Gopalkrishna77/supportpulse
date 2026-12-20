package com.supportpulse.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import com.supportpulse.IntegrationTest;

import jakarta.servlet.http.Cookie;

class DemoTest extends IntegrationTest {

	@Autowired
	DemoSandboxes sandboxes;

	@Autowired
	DemoController controller;

	@Autowired
	DemoPool pool;

	@Autowired
	TransactionTemplate transactions;

	@BeforeEach
	void resetLimits() {
		controller.resetLimits();
	}

	Cookie startDemo() throws Exception {
		return sessionCookie(send(post("/api/v1/demo/start"), null, "{}").andExpect(status().isNoContent()).andReturn());
	}

	UUID organizationOf(Cookie session) throws Exception {
		return UUID.fromString(json(getAs(session, "/api/v1/auth/me").andReturn(), "$.organization.id"));
	}

	@Test
	void aVisitorGetsAFullSandboxOfTheirOwn() throws Exception {
		Cookie visitor = startDemo();

		getAs(visitor, "/api/v1/auth/me").andExpect(status().isOk())
			.andExpect(jsonPath("$.user.fullName").value("Demo Visitor"))
			.andExpect(jsonPath("$.role").value("ADMIN"))
			.andExpect(jsonPath("$.organization.name").value("Cloudharbor"))
			.andExpect(jsonPath("$.organization.demoExpiresAt").isNotEmpty());
		getAs(visitor, "/api/v1/organization").andExpect(jsonPath("$.profile.ticketPrefix").value("CH-"))
			.andExpect(jsonPath("$.profile.timeZone").value("Europe/London"));
		// The visitor and eight support staff: two team leads, five agents and an analyst.
		getAs(visitor, "/api/v1/members").andExpect(jsonPath("$.items.length()").value(9))
			.andExpect(jsonPath("$.items[?(@.role == 'TEAM_LEAD')]", org.hamcrest.Matchers.hasSize(2)))
			.andExpect(jsonPath("$.items[?(@.role == 'AGENT')]", org.hamcrest.Matchers.hasSize(5)));
		getAs(visitor, "/api/v1/teams").andExpect(jsonPath("$.teams.length()").value(2));
		getAs(visitor, "/api/v1/categories").andExpect(jsonPath("$.categories.length()").value(8));
		getAs(visitor, "/api/v1/companies").andExpect(jsonPath("$.totalItems").value(10));
		getAs(visitor, "/api/v1/tickets?queue=ALL").andExpect(jsonPath("$.totalItems").value(org.hamcrest.Matchers.greaterThan(250)));
		getAs(visitor, "/api/v1/tickets/queues").andExpect(jsonPath("$.mine").value(2))
			.andExpect(jsonPath("$.unassigned").value(org.hamcrest.Matchers.greaterThan(0)));
		// Every ticket's history runs forwards in time and ends before now.
		assertThat(jdbc.sql("""
				SELECT count(*) FROM ticket t WHERE t.organization_id = :org AND (t.updated_at > now()
				   OR EXISTS (SELECT 1 FROM ticket_event e WHERE e.ticket_id = t.id AND e.created_at < t.created_at))
				""").param("org", organizationOf(visitor)).query(Integer.class).single()).isZero();
		// Six months of figures, none of them empty, and no impossible ones.
		getAs(visitor, "/api/v1/analytics?weeks=26").andExpect(status().isOk())
			.andExpect(jsonPath("$.totals.created").value(org.hamcrest.Matchers.greaterThan(250)))
			.andExpect(jsonPath("$.totals.reopened.reopened").value(org.hamcrest.Matchers.greaterThan(5)))
			.andExpect(jsonPath("$.categories.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(8)));
		assertThat(jdbc.sql("""
				SELECT count(*) FROM sla_timer WHERE organization_id = :org AND (stopped_at < started_at OR breached_at > stopped_at)
				""").param("org", organizationOf(visitor)).query(Integer.class).single()).isZero();
		// Conversations with replies, notes and customer answers; no note ever reached an email.
		UUID demoOrg = organizationOf(visitor);
		assertThat(jdbc.sql("SELECT count(*) FROM ticket_message WHERE organization_id = :org AND visibility = 'INTERNAL'")
			.param("org", demoOrg).query(Integer.class).single()).isGreaterThan(5);
		assertThat(jdbc.sql("SELECT count(*) FROM ticket_message WHERE organization_id = :org AND author_kind = 'CUSTOMER'")
			.param("org", demoOrg).query(Integer.class).single()).isGreaterThanOrEqualTo(5);
		assertThat(jdbc.sql("""
				SELECT count(*) FROM email_message e WHERE e.organization_id = :org AND EXISTS (
				    SELECT 1 FROM ticket_message m WHERE m.organization_id = :org AND m.visibility = 'INTERNAL'
				      AND position(m.body IN e.body_text) > 0)
				""").param("org", demoOrg).query(Integer.class).single()).isZero();
		getAs(visitor, "/api/v1/saved-replies").andExpect(jsonPath("$.items.length()").value(4));
		getAs(visitor, "/api/v1/audit-events").andExpect(status().isOk());

		// A second visitor sees only their own sandbox.
		Cookie other = startDemo();
		assertThat(organizationOf(other)).isNotEqualTo(organizationOf(visitor));
	}

	@Test
	void theVisitorCanLookAtThePortalAsTheSampleCustomerAndComeBack() throws Exception {
		Cookie visitor = startDemo();
		UUID demo = organizationOf(visitor);
		var switched = send(post("/api/v1/demo/switch"), visitor, "{\"to\": \"customer\"}").andExpect(status().isNoContent())
			.andReturn();
		Cookie customer = sessionCookie(switched);
		getAs(customer, "/api/v1/auth/me").andExpect(jsonPath("$.role").value("CUSTOMER"))
			.andExpect(jsonPath("$.user.fullName").value("Rosa Diaz"));
		assertThat(organizationOf(customer)).isEqualTo(demo);
		getAs(customer, "/api/v1/portal/tickets?status=ALL").andExpect(jsonPath("$.totalItems").value(3));
		getAs(customer, "/api/v1/tickets?queue=ALL").andExpect(status().isForbidden());
		// Rosa has a resolved request to rate, and other customers' ratings are already in.
		assertThat(jdbc.sql("SELECT count(*) FROM satisfaction WHERE organization_id = :org").param("org", demo)
			.query(Integer.class).single()).isGreaterThan(90);
		assertThat(jdbc.sql("SELECT count(*) FROM satisfaction s JOIN contact k ON k.id = s.contact_id WHERE k.full_name = 'Rosa Diaz'")
			.query(Integer.class).single()).isZero();

		Cookie back = sessionCookie(send(post("/api/v1/demo/switch"), customer, "{\"to\": \"admin\"}")
			.andExpect(status().isNoContent()).andReturn());
		getAs(back, "/api/v1/auth/me").andExpect(jsonPath("$.role").value("ADMIN"));

		// Nowhere but a demo.
		Cookie real = register("Acme", "Ada Owner", "ada@example.test");
		send(post("/api/v1/demo/switch"), real, "{\"to\": \"customer\"}").andExpect(status().isNotFound());
	}

	@Test
	void aDemoPreparedInAdvanceIsGivenToOneVisitorOnly() {
		assertThat(pool.prepare()).isTrue();
		// One is enough.
		assertThat(pool.prepare()).isFalse();
		UUID mine = pool.take(java.time.Duration.ofHours(6));
		assertThat(mine).isNotNull();
		assertThat(pool.take(java.time.Duration.ofHours(6))).isNull();
		assertThat(jdbc.sql("SELECT demo_expires_at > now() + interval '5 hours' FROM organization WHERE id = :id").param("id", mine)
			.query(Boolean.class).single()).isTrue();

		// One nobody took is thrown away and replaced, rather than handed out stale.
		assertThat(pool.prepare()).isTrue();
		jdbc.sql("UPDATE organization SET demo_expires_at = now() - interval '1 minute' WHERE demo_waiting").update();
		assertThat(pool.take(java.time.Duration.ofHours(6))).isNull();
		assertThat(pool.prepare()).isTrue();
		assertThat(jdbc.sql("SELECT count(*) FROM organization WHERE is_demo").query(Integer.class).single()).isEqualTo(2);
	}

	@Test
	void demoPeopleCannotSignInWithAPassword() throws Exception {
		Cookie visitor = startDemo();
		String email = json(getAs(visitor, "/api/v1/auth/me").andReturn(), "$.user.email");
		assertThat(email).endsWith("@demo.supportpulse.invalid");
		send(post("/api/v1/auth/login"), null, """
				{"email": "%s", "password": "%s"}
				""".formatted(email, PASSWORD)).andExpect(status().isUnauthorized());
	}

	@Test
	void expiredSandboxesAreDeletedCompletelyAndNothingElseIs() throws Exception {
		Cookie real = register("Acme", "Ada Owner", "ada@example.test");
		Cookie visitor = startDemo();
		UUID demo = organizationOf(visitor);
		Cookie keeper = startDemo();

		jdbc.sql("UPDATE organization SET demo_expires_at = now() - interval '1 minute' WHERE id = :id")
			.param("id", demo)
			.update();
		assertThat(sandboxes.deleteExpired()).isEqualTo(1);

		assertThat(jdbc.sql("SELECT count(*) FROM organization WHERE id = :id").param("id", demo).query(Integer.class)
			.single()).isZero();
		assertThat(jdbc.sql("SELECT count(*) FROM app_user WHERE email LIKE '%.invalid'").query(Integer.class).single())
			// The other sandbox's people: the visitor, eight staff and the sample customer.
			.isEqualTo(10);
		getAs(visitor, "/api/v1/auth/me").andExpect(status().isUnauthorized());
		getAs(real, "/api/v1/auth/me").andExpect(status().isOk());
		getAs(keeper, "/api/v1/members").andExpect(jsonPath("$.items.length()").value(9));
	}

	@Test
	void theDatabaseStillRefusesToDeleteRealOrganisationsRecords() throws Exception {
		Cookie real = register("Acme", "Ada Owner", "ada@example.test");
		UUID realOrg = organizationOf(real);
		UUID demo = organizationOf(startDemo());

		// The clean-up refuses anything not marked as a demo.
		assertThatThrownBy(() -> transactions.executeWithoutResult(s -> sandboxes.delete(realOrg)))
			.isInstanceOf(IllegalArgumentException.class);
		// Naming one organisation for deletion does not unlock another's audit log.
		assertThatThrownBy(() -> transactions.executeWithoutResult(s -> {
			jdbc.sql("SELECT set_config('app.purge_organization', :org, true)").param("org", demo.toString())
				.query()
				.singleRow();
			jdbc.sql("DELETE FROM audit_event WHERE organization_id = :org").param("org", realOrg).update();
		})).hasMessageContaining("audit events cannot be changed or deleted");
		// And edits stay impossible even inside a sandbox being deleted.
		assertThatThrownBy(() -> transactions.executeWithoutResult(s -> {
			jdbc.sql("SELECT set_config('app.purge_organization', :org, true)").param("org", demo.toString())
				.query()
				.singleRow();
			jdbc.sql("UPDATE audit_event SET action = 'x' WHERE organization_id = :org").param("org", demo).update();
		})).hasMessageContaining("audit events cannot be changed or deleted");
	}

	@Test
	void demoStartsAreLimitedPerAddress() throws Exception {
		for (int i = 0; i < 10; i++) {
			startDemo();
		}
		send(post("/api/v1/demo/start"), null, "{}").andExpect(status().isTooManyRequests());
	}

	@Test
	void statusTellsTheWebAppWhatIsOn() throws Exception {
		mvc.perform(get("/api/v1/status"))
			.andExpect(jsonPath("$.features.registration").value(true))
			.andExpect(jsonPath("$.features.demo").value(true));
	}
}
