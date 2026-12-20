package com.supportpulse.tickets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import com.supportpulse.IntegrationTest;
import com.supportpulse.shared.ApiException;

import jakarta.servlet.http.Cookie;

class ConversationTest extends IntegrationTest {

	static final byte[] PDF = "%PDF-1.4\n1 0 obj << >> endobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);
	static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D };

	@Autowired
	ConversationQueries queries;

	@Autowired
	ConversationService service;

	Cookie admin;
	Cookie lead;
	Cookie agent;
	Cookie analyst;
	UUID org;
	String care;
	String ticket;

	@BeforeEach
	void setUp() throws Exception {
		admin = register("Acme Support", "Ada Admin", "ada@example.test");
		org = UUID.fromString(json(getAs(admin, "/api/v1/auth/me").andReturn(), "$.organization.id"));
		lead = addMember(admin, "Lee Lead", "lee@example.test", "TEAM_LEAD");
		agent = addMember(admin, "Aga Agent", "aga@example.test", "AGENT");
		analyst = addMember(admin, "Ana Lyst", "ana@example.test", "ANALYST");
		care = json(postAs(admin, "/api/v1/teams", "{\"name\": \"Customer Care\"}").andReturn(), "$.id");
		putAs(admin, "/api/v1/teams/" + care + "/members", "{\"userIds\": [\"%s\", \"%s\"]}".formatted(user("lee"), user("aga")))
			.andExpect(status().isOk());
		ticket = create("Card declined");
	}

	String user(String name) {
		return jdbc.sql("SELECT id FROM app_user WHERE email = :e").param("e", name + "@example.test").query(String.class).single();
	}

	String create(String subject) throws Exception {
		return json(postAs(agent, "/api/v1/tickets", """
				{"subject": "%s", "description": "My card was declined when upgrading.", "requesterName": "Rosa Diaz",
				 "requesterEmail": "rosa@lakeside.example", "teamId": "%s", "idempotencyKey": "%s"}
				""".formatted(subject, care, UUID.randomUUID())).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	ResultActions post(Cookie who, String id, String visibility, String body, String[] params, MockMultipartFile... files)
			throws Exception {
		var request = multipart("/api/v1/tickets/" + id + "/messages").param("visibility", visibility).param("body", body);
		for (int i = 0; i + 1 < params.length; i += 2) {
			request.param(params[i], params[i + 1]);
		}
		for (MockMultipartFile f : files) {
			request.file(f);
		}
		return mvc.perform(request.with(csrf()).cookie(who));
	}

	ResultActions post(Cookie who, String id, String visibility, String body) throws Exception {
		return post(who, id, visibility, body, new String[0]);
	}

	int version(String id) throws Exception {
		return Integer.parseInt(json(getAs(admin, "/api/v1/tickets/" + id).andReturn(), "$.version"));
	}

	List<String> emailsTo(String address) {
		return jdbc.sql("SELECT body_text FROM email_message WHERE to_address = :to ORDER BY created_at")
			.param("to", address)
			.query(String.class)
			.list();
	}

	@Test
	void internalNotesNeverReachTheCustomer() throws Exception {
		post(agent, ticket, "INTERNAL", "Card on file expired last week; check the billing system.")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.ticket.status").value("NEW"))
			.andExpect(jsonPath("$.ticket.firstRespondedAt").isEmpty());
		assertThat(emailsTo("rosa@lakeside.example")).isEmpty();

		post(agent, ticket, "PUBLIC", "Your card has expired. Could you add a new one under Billing?")
			.andExpect(status().isCreated())
			// A public reply opens a new ticket and stops the first-response clock.
			.andExpect(jsonPath("$.ticket.status").value("OPEN"))
			.andExpect(jsonPath("$.ticket.firstRespondedAt").isNotEmpty())
			.andExpect(jsonPath("$.ticket.conversation[*].visibility", contains("PUBLIC", "INTERNAL", "PUBLIC")))
			.andExpect(jsonPath("$.ticket.conversation[2].delivery.status").value("CAPTURED"))
			.andExpect(jsonPath("$.ticket.conversation[2].delivery.to").value("rosa@lakeside.example"))
			.andExpect(jsonPath("$.ticket.conversation[1].delivery").isEmpty());

		List<String> emails = emailsTo("rosa@lakeside.example");
		assertThat(emails).hasSize(1);
		assertThat(emails.get(0)).contains("Hi Rosa,", "Your card has expired", "Aga").doesNotContain("billing system");
		String subject = jdbc.sql("SELECT subject FROM email_message WHERE to_address = 'rosa@lakeside.example'")
			.query(String.class).single();
		assertThat(subject).isEqualTo("[T-1001] Card declined");

		// What customers may read holds the opening message and the reply, never the note.
		var forCustomer = queries.conversation(UUID.fromString(ticket), true);
		assertThat(forCustomer).extracting(ConversationQueries.Item::body)
			.containsExactly("My card was declined when upgrading.", "Your card has expired. Could you add a new one under Billing?");
		assertThat(forCustomer).allSatisfy(i -> assertThat(i.delivery()).isNull());

		// Analysts read everything; nobody can edit or delete a message.
		getAs(analyst, "/api/v1/tickets/" + ticket).andExpect(jsonPath("$.conversation.length()").value(3));
		post(analyst, ticket, "INTERNAL", "Me too").andExpect(status().isForbidden());
		assertThatThrownBy(() -> jdbc.sql("UPDATE ticket_message SET body = 'x'").update())
			.hasMessageContaining("cannot be changed or deleted");
	}

	@Test
	void repliesMoveTheTicketOnAndSayWhenOthersWroteMeanwhile() throws Exception {
		long seen = Long.parseLong(json(getAs(lead, "/api/v1/tickets/" + ticket).andReturn(), "$.lastSeq"));
		post(agent, ticket, "PUBLIC", "Could you send a screenshot?", new String[] { "afterStatus", "PENDING" })
			.andExpect(jsonPath("$.ticket.status").value("PENDING"))
			.andExpect(jsonPath("$.othersReplied").value(0));
		// The lead wrote theirs before seeing Aga's reply: both are kept, and the lead is told.
		post(lead, ticket, "INTERNAL", "I'll take the refund side.", new String[] { "lastSeenSeq", String.valueOf(seen) })
			.andExpect(status().isCreated()).andExpect(jsonPath("$.othersReplied").value(1));
		post(agent, ticket, "INTERNAL", "x", new String[] { "afterStatus", "RESOLVED" }).andExpect(status().isBadRequest());
		post(agent, ticket, "PUBLIC", "  ").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("body"));

		// The customer answers: a ticket waiting on them opens again.
		var contact = UUID.fromString(json(getAs(admin, "/api/v1/tickets/" + ticket).andReturn(), "$.requester.id"));
		service.addCustomerMessage(org, UUID.fromString(ticket), contact, "Here it is.", List.of(), Instant.now());
		getAs(agent, "/api/v1/tickets/" + ticket).andExpect(jsonPath("$.status").value("OPEN"))
			.andExpect(jsonPath("$.conversation[-1:].authorKind").value(contains("CUSTOMER")))
			.andExpect(jsonPath("$.events[-1:].actor").value(contains((Object) null)));

		post(agent, ticket, "PUBLIC", "Fixed, thanks!", new String[] { "afterStatus", "RESOLVED" })
			.andExpect(jsonPath("$.ticket.status").value("RESOLVED"));
		patchAs(agent, "/api/v1/tickets/" + ticket, "{\"version\": %d, \"status\": \"CLOSED\"}".formatted(version(ticket)));
		post(agent, ticket, "PUBLIC", "One more thing").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("closed"));
		assertThatThrownBy(() -> service.addCustomerMessage(org, UUID.fromString(ticket),
				contact, "Hello again", List.of(), Instant.now())).isInstanceOf(ApiException.class);
	}

	@Test
	void attachmentsAreCheckedByContentAndOnlyStaffOfThisOrganisationDownloadThem() throws Exception {
		var pdf = new MockMultipartFile("files", "invoice.pdf", "application/pdf", PDF);
		var png = new MockMultipartFile("files", "screen shot.png", "image/png", PNG);
		String body = post(agent, ticket, "PUBLIC", "Here is your invoice.", new String[0], pdf, png)
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.ticket.conversation[1].files[*].contentType", contains("application/pdf", "image/png")))
			.andReturn().getResponse().getContentAsString();
		String fileId = com.jayway.jsonpath.JsonPath.read(body, "$.ticket.conversation[1].files[0].id");
		assertThat(emailsTo("rosa@lakeside.example").get(0)).contains("2 files are attached");

		getAs(analyst, "/api/v1/tickets/" + ticket + "/attachments/" + fileId).andExpect(status().isOk())
			.andExpect(header().string("Content-Type", "application/pdf"))
			.andExpect(header().string("X-Content-Type-Options", "nosniff"))
			.andExpect(header().string("Content-Disposition", containsString("attachment")))
			.andExpect(header().string("Content-Disposition", containsString("invoice.pdf")));
		// The right file, but asked for through another ticket: not found.
		String other = create("Another");
		getAs(agent, "/api/v1/tickets/" + other + "/attachments/" + fileId).andExpect(status().isNotFound());
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/tickets/" + ticket + "/attachments/" + fileId).andExpect(status().isNotFound());

		// A program renamed to .pdf, an archive and an oversized file are refused, and nothing is saved.
		post(agent, ticket, "PUBLIC", "x", new String[0],
				new MockMultipartFile("files", "invoice.pdf", "application/pdf", new byte[] { 'M', 'Z', 0, 1, 2 }))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("file_type"));
		post(agent, ticket, "PUBLIC", "x", new String[0],
				new MockMultipartFile("files", "logs.zip", "application/zip", new byte[] { 'P', 'K', 3, 4, 0 }))
			.andExpect(status().isBadRequest());
		byte[] big = new byte[AttachmentTypes.MAX_FILE_BYTES + 1];
		Arrays.fill(big, (byte) 'a');
		post(agent, ticket, "PUBLIC", "x", new String[0], new MockMultipartFile("files", "big.txt", "text/plain", big))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("file_too_large"));
		assertThat(jdbc.sql("SELECT count(*) FROM ticket_message").query(Integer.class).single()).isEqualTo(1);

		// Files on an internal note are staff-only, even through the customer-facing lookup.
		String noteBody = post(agent, ticket, "INTERNAL", "Log from their browser", new String[0],
				new MockMultipartFile("files", "console.log", "text/plain", "Error: 402".getBytes(StandardCharsets.UTF_8)))
			.andReturn().getResponse().getContentAsString();
		String logId = com.jayway.jsonpath.JsonPath.read(noteBody, "$.ticket.conversation[2].files[0].id");
		getAs(agent, "/api/v1/tickets/" + ticket + "/attachments/" + logId).andExpect(status().isOk());
		assertThatThrownBy(() -> service.attachment(org, UUID.fromString(ticket),
				UUID.fromString(logId), true)).isInstanceOf(ApiException.class);
	}

	@Test
	void duplicatesMergeIntoOneConversationAndTheCustomerIsTold() throws Exception {
		String duplicate = create("Card declined again");
		post(agent, duplicate, "PUBLIC", "Looking into it.");
		postAs(agent, "/api/v1/tickets/" + duplicate + "/merge", "{\"version\": %d, \"targetId\": \"%s\"}".formatted(version(duplicate), duplicate))
			.andExpect(status().isBadRequest());
		postAs(agent, "/api/v1/tickets/" + duplicate + "/merge", "{\"version\": %d, \"targetId\": \"%s\"}".formatted(version(duplicate) - 1, ticket))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("stale"));

		postAs(agent, "/api/v1/tickets/" + duplicate + "/merge", "{\"version\": %d, \"targetId\": \"%s\"}".formatted(version(duplicate), ticket))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("CLOSED"))
			.andExpect(jsonPath("$.mergedInto.name").value("T-1001"))
			.andExpect(jsonPath("$.conversation[-1:].authorKind").value(contains("SYSTEM")));
		getAs(agent, "/api/v1/tickets/" + ticket)
			.andExpect(jsonPath("$.mergedFrom[0].name").value("T-1002"))
			.andExpect(jsonPath("$.conversation[?(@.fromTicket.number == 'T-1002')].body", contains("My card was declined when upgrading.",
					"Looking into it.", "We've merged this request into T-1001 so everything about it is in one place. We'll reply there.")))
			.andExpect(jsonPath("$.events[-1:].kind").value(contains("MERGED_FROM")));
		assertThat(emailsTo("rosa@lakeside.example")).last().asString().contains("merged your request T-1002 into T-1001");
		getAs(admin, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("ticket.merged"));

		// It can't be merged again, and nothing merges into a closed ticket.
		postAs(agent, "/api/v1/tickets/" + duplicate + "/merge", "{\"version\": %d, \"targetId\": \"%s\"}".formatted(version(duplicate), ticket))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("closed"));
		String third = create("Third");
		postAs(agent, "/api/v1/tickets/" + third + "/merge", "{\"version\": %d, \"targetId\": \"%s\"}".formatted(version(third), duplicate))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("target_closed"));
	}

	@Test
	void sharedRepliesBelongToLeadsAndOwnRepliesToTheirAgent() throws Exception {
		postAs(agent, "/api/v1/saved-replies", "{\"title\": \"Shared?\", \"body\": \"x\", \"shared\": true}")
			.andExpect(status().isForbidden());
		String mine = json(postAs(agent, "/api/v1/saved-replies", """
				{"title": "My sign-off", "body": "Thanks, {{customer.firstName}}!"}
				""").andExpect(status().isCreated()).andExpect(jsonPath("$.shared").value(false)).andReturn(), "$.id");
		String shared = json(postAs(lead, "/api/v1/saved-replies", """
				{"title": "Card expired", "body": "Hi {{customer.firstName}}, your card has expired.", "shared": true}
				""").andExpect(status().isCreated()).andReturn(), "$.id");
		getAs(agent, "/api/v1/saved-replies").andExpect(jsonPath("$.items[*].title", contains("Card expired", "My sign-off")))
			.andExpect(jsonPath("$.items[0].canEdit").value(false))
			.andExpect(jsonPath("$.canShare").value(false));
		putAs(agent, "/api/v1/saved-replies/" + shared, "{\"title\": \"Mine now\", \"body\": \"x\"}").andExpect(status().isForbidden());
		// Another person never sees an agent's own replies.
		getAs(lead, "/api/v1/saved-replies").andExpect(jsonPath("$.items.length()").value(1));
		putAs(lead, "/api/v1/saved-replies/" + mine, "{\"title\": \"x\", \"body\": \"x\"}").andExpect(status().isNotFound());
		deleteAs(agent, "/api/v1/saved-replies/" + mine).andExpect(status().isNoContent());
		getAs(analyst, "/api/v1/saved-replies").andExpect(jsonPath("$.items.length()").value(1));
	}
}
