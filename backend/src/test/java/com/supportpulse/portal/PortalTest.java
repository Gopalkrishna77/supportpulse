package com.supportpulse.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import com.supportpulse.IntegrationTest;

import jakarta.servlet.http.Cookie;

class PortalTest extends IntegrationTest {

	static final byte[] PDF = "%PDF-1.4\n%%EOF".getBytes(StandardCharsets.US_ASCII);

	Cookie admin;
	Cookie lead;
	Cookie agent;
	String care;
	String billing;
	String rosa;
	String ben;

	@BeforeEach
	void setUp() throws Exception {
		admin = register("Acme Support", "Ada Admin", "ada@example.test");
		lead = addMember(admin, "Lee Lead", "lee@example.test", "TEAM_LEAD");
		agent = addMember(admin, "Aga Agent", "aga@example.test", "AGENT");
		care = json(postAs(admin, "/api/v1/teams", "{\"name\": \"Customer Care\"}").andReturn(), "$.id");
		putAs(admin, "/api/v1/teams/" + care + "/members", "{\"userIds\": [\"%s\"]}".formatted(user("aga@example.test")))
			.andExpect(status().isOk());
		billing = json(postAs(admin, "/api/v1/categories", "{\"name\": \"Billing\", \"teamId\": \"%s\"}".formatted(care))
			.andReturn(), "$.id");
		rosa = contact("Rosa Diaz", "rosa@lakeside.example");
		ben = contact("Ben Carter", "ben@lakeside.example");
	}

	String user(String email) {
		return jdbc.sql("SELECT id FROM app_user WHERE email = :e").param("e", email).query(String.class).single();
	}

	String contact(String name, String email) throws Exception {
		return json(postAs(agent, "/api/v1/contacts", "{\"fullName\": \"%s\", \"email\": \"%s\"}".formatted(name, email))
			.andExpect(status().isCreated()).andReturn(), "$.id");
	}

	/** Invites the contact and accepts as them: returns their portal session. */
	Cookie customer(String contactId, String email, String name) throws Exception {
		postAs(agent, "/api/v1/contacts/" + contactId + "/portal-invitation", "{}").andExpect(status().isOk())
			.andExpect(jsonPath("$.portal.invitedAt").isNotEmpty());
		var result = send(post("/api/v1/invitations/accept"), null, """
				{"token": "%s", "fullName": "%s", "password": "%s"}
				""".formatted(lastTokenSentTo(email), name, PASSWORD)).andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value("CUSTOMER"))
			.andReturn();
		return sessionCookie(result);
	}

	String ticketFor(String contactId, String subject) throws Exception {
		return json(postAs(agent, "/api/v1/tickets", """
				{"subject": "%s", "description": "Raised by phone.", "requesterId": "%s", "teamId": "%s", "idempotencyKey": "%s"}
				""".formatted(subject, contactId, care, UUID.randomUUID())).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	ResultActions staffReply(String ticket, String visibility, String body, MockMultipartFile... files) throws Exception {
		var request = multipart("/api/v1/tickets/" + ticket + "/messages").param("visibility", visibility).param("body", body);
		for (MockMultipartFile f : files) {
			request.file(f);
		}
		return mvc.perform(request.with(csrf()).cookie(agent));
	}

	ResultActions portalPost(Cookie who, String url, String[] params, MockMultipartFile... files) throws Exception {
		var request = multipart(url);
		for (int i = 0; i + 1 < params.length; i += 2) {
			request.param(params[i], params[i + 1]);
		}
		for (MockMultipartFile f : files) {
			request.file(f);
		}
		return mvc.perform(request.with(csrf()).cookie(who));
	}

	int version(String id) throws Exception {
		return Integer.parseInt(json(getAs(admin, "/api/v1/tickets/" + id).andReturn(), "$.version"));
	}

	@Test
	void anInvitedCustomerSignsInToThePortalAndNothingElse() throws Exception {
		// While the invitation is open, the address it went to can't change.
		postAs(agent, "/api/v1/contacts/" + rosa + "/portal-invitation", "{}").andExpect(status().isOk());
		putAs(agent, "/api/v1/contacts/" + rosa, "{\"fullName\": \"Rosa Diaz\", \"email\": \"rosa@elsewhere.example\"}")
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("portal_email"));
		Cookie customer = customer(rosa, "rosa@lakeside.example", "Rosa Diaz");
		assertThat(jdbc.sql("SELECT DISTINCT subject FROM email_message WHERE kind = 'portal_invitation'").query(String.class)
			.single()).isEqualTo("Your Acme Support support portal account");

		getAs(customer, "/api/v1/portal/profile").andExpect(jsonPath("$.name").value("Rosa Diaz"))
			.andExpect(jsonPath("$.organizationName").value("Acme Support"));
		getAs(agent, "/api/v1/contacts/" + rosa).andExpect(jsonPath("$.portal.active").value(true))
			.andExpect(jsonPath("$.portal.canInvite").value(false));
		// Once linked, the contact's address can change without losing the account.
		putAs(agent, "/api/v1/contacts/" + rosa, "{\"fullName\": \"Rosa Diaz\", \"email\": \"rosa@new.example\"}")
			.andExpect(status().isOk());
		getAs(customer, "/api/v1/portal/profile").andExpect(jsonPath("$.email").value("rosa@new.example"));

		// Customers aren't on the team, and staff pages refuse them.
		getAs(admin, "/api/v1/members").andExpect(jsonPath("$.items[*].fullName").value(
				org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("Rosa Diaz"))));
		for (String path : new String[] { "/api/v1/members", "/api/v1/tickets?queue=ALL", "/api/v1/contacts",
				"/api/v1/saved-replies", "/api/v1/audit-events" }) {
			getAs(customer, path).andExpect(status().isForbidden());
		}
		// Staff don't use the portal.
		getAs(agent, "/api/v1/portal/tickets").andExpect(status().isForbidden());

		// Taking access away stops the account at once.
		postAs(agent, "/api/v1/contacts/" + rosa + "/portal-removal", "{}").andExpect(status().isForbidden());
		postAs(lead, "/api/v1/contacts/" + rosa + "/portal-removal", "{}").andExpect(status().isOk())
			.andExpect(jsonPath("$.portal.active").value(false));
		assertThat(getAs(customer, "/api/v1/portal/profile").andReturn().getResponse().getStatus()).isIn(401, 403);
	}

	@Test
	void customersSeeOnlyTheirOwnRequestsAndNeverAnInternalNote() throws Exception {
		Cookie rosaPortal = customer(rosa, "rosa@lakeside.example", "Rosa Diaz");
		customer(ben, "ben@lakeside.example", "Ben Carter");
		String mine = ticketFor(rosa, "Card declined");
		String bens = ticketFor(ben, "Refund a class pass");
		staffReply(mine, "INTERNAL", "Card expired; check billing system.",
				new MockMultipartFile("files", "notes.txt", "text/plain", "internal".getBytes(StandardCharsets.UTF_8)));
		String reply = staffReply(mine, "PUBLIC", "Your card expired; here is how to update it.",
				new MockMultipartFile("files", "guide.pdf", "application/pdf", PDF)).andReturn().getResponse().getContentAsString();
		String noteFile = com.jayway.jsonpath.JsonPath.read(reply, "$.ticket.conversation[1].files[0].id");
		String guide = com.jayway.jsonpath.JsonPath.read(reply, "$.ticket.conversation[2].files[0].id");
		String bensFileReply = staffReply(bens, "PUBLIC", "Refunded.",
				new MockMultipartFile("files", "refund.pdf", "application/pdf", PDF)).andReturn().getResponse().getContentAsString();
		String bensFile = com.jayway.jsonpath.JsonPath.read(bensFileReply, "$.ticket.conversation[1].files[0].id");

		getAs(rosaPortal, "/api/v1/portal/tickets?status=ALL").andExpect(jsonPath("$.totalItems").value(1))
			.andExpect(jsonPath("$.items[0].subject").value("Card declined"));
		getAs(rosaPortal, "/api/v1/portal/tickets/" + mine)
			.andExpect(jsonPath("$.conversation[*].body", contains("Raised by phone.", "Your card expired; here is how to update it.")))
			.andExpect(jsonPath("$.conversation[1].delivery").isEmpty())
			.andExpect(jsonPath("$.conversation[1].files[0].name").value("guide.pdf"));
		getAs(rosaPortal, "/api/v1/portal/tickets/" + mine + "/attachments/" + guide).andExpect(status().isOk());
		getAs(rosaPortal, "/api/v1/portal/tickets/" + mine + "/attachments/" + noteFile).andExpect(status().isNotFound());

		// Ben's request doesn't exist as far as Rosa can tell.
		getAs(rosaPortal, "/api/v1/portal/tickets/" + bens).andExpect(status().isNotFound());
		getAs(rosaPortal, "/api/v1/portal/tickets/" + bens + "/attachments/" + bensFile).andExpect(status().isNotFound());
		getAs(rosaPortal, "/api/v1/portal/tickets/" + mine + "/attachments/" + bensFile).andExpect(status().isNotFound());
		portalPost(rosaPortal, "/api/v1/portal/tickets/" + bens + "/messages", new String[] { "body", "Hello?" })
			.andExpect(status().isNotFound());
		postAs(rosaPortal, "/api/v1/portal/tickets/" + bens + "/rating", "{\"score\": \"GOOD\"}").andExpect(status().isNotFound());

		// Staff merge Ben's request into Rosa's: Rosa still never sees Ben's messages.
		postAs(agent, "/api/v1/tickets/" + bens + "/merge", "{\"version\": %d, \"targetId\": \"%s\"}".formatted(version(bens), mine))
			.andExpect(status().isOk());
		getAs(agent, "/api/v1/tickets/" + mine).andExpect(jsonPath("$.conversation[?(@.body == 'Refunded.')]").isNotEmpty());
		getAs(rosaPortal, "/api/v1/portal/tickets/" + mine)
			.andExpect(jsonPath("$.conversation[?(@.body == 'Refunded.')]").isEmpty())
			.andExpect(jsonPath("$.conversation.length()").value(2));
		getAs(rosaPortal, "/api/v1/portal/tickets/" + mine + "/attachments/" + bensFile).andExpect(status().isNotFound());
	}

	@Test
	void aCustomerRaisesARequestWithFilesRepliesAndRatesTheAnswer() throws Exception {
		Cookie portal = customer(rosa, "rosa@lakeside.example", "Rosa Diaz");
		String key = UUID.randomUUID().toString();
		String[] fields = { "subject", "Invoice shows the wrong plan", "description", "We're on Studio, the invoice says Starter.",
				"categoryId", billing, "idempotencyKey", key };
		String id = json(portalPost(portal, "/api/v1/portal/tickets", fields,
				new MockMultipartFile("files", "invoice.pdf", "application/pdf", PDF)).andExpect(status().isCreated()).andReturn(), "$.id");
		// Sending it twice makes one request.
		portalPost(portal, "/api/v1/portal/tickets", fields).andExpect(jsonPath("$.id").value(id));
		portalPost(portal, "/api/v1/portal/tickets", new String[] { "subject", "x", "idempotencyKey", UUID.randomUUID().toString() })
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("description"));

		getAs(agent, "/api/v1/tickets/" + id).andExpect(jsonPath("$.channel").value("PORTAL"))
			.andExpect(jsonPath("$.team.name").value("Customer Care"))
			.andExpect(jsonPath("$.requester.name").value("Rosa Diaz"))
			.andExpect(jsonPath("$.conversation[0].files[0].name").value("invoice.pdf"))
			.andExpect(jsonPath("$.events[0].actor").value("Rosa Diaz"));
		assertThat(jdbc.sql("SELECT count(*) FROM email_message WHERE kind = 'TICKET_RECEIVED' AND to_address = 'rosa@lakeside.example'")
			.query(Integer.class).single()).isEqualTo(1);

		// Asked for more, she answers, and the ticket opens again.
		mvc.perform(multipart("/api/v1/tickets/" + id + "/messages").param("visibility", "PUBLIC")
			.param("body", "Which month?").param("afterStatus", "PENDING").with(csrf()).cookie(agent)).andExpect(status().isCreated());
		postAs(portal, "/api/v1/portal/tickets/" + id + "/rating", "{\"score\": \"GOOD\"}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("not_resolved"));
		portalPost(portal, "/api/v1/portal/tickets/" + id + "/messages", new String[] { "body", "December." })
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("OPEN"))
			.andExpect(jsonPath("$.conversation[-1:].authorName").value(contains("Rosa Diaz")));

		patchAs(agent, "/api/v1/tickets/" + id, "{\"version\": %d, \"status\": \"RESOLVED\"}".formatted(version(id)));
		getAs(portal, "/api/v1/portal/tickets/" + id).andExpect(jsonPath("$.canRate").value(true));
		postAs(portal, "/api/v1/portal/tickets/" + id + "/rating", "{\"score\": \"GREAT\"}").andExpect(status().isBadRequest());
		postAs(portal, "/api/v1/portal/tickets/" + id + "/rating", "{\"score\": \"GOOD\", \"comment\": \"Thanks!\"}")
			.andExpect(status().isOk()).andExpect(jsonPath("$.rating.score").value("GOOD"))
			.andExpect(jsonPath("$.canRate").value(false));
		postAs(portal, "/api/v1/portal/tickets/" + id + "/rating", "{\"score\": \"POOR\"}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("already_rated"));
		getAs(agent, "/api/v1/tickets/" + id).andExpect(jsonPath("$.satisfaction.comment").value("Thanks!"));

		patchAs(agent, "/api/v1/tickets/" + id, "{\"version\": %d, \"status\": \"CLOSED\"}".formatted(version(id)));
		portalPost(portal, "/api/v1/portal/tickets/" + id + "/messages", new String[] { "body", "One more thing" })
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("closed"));
	}
}
