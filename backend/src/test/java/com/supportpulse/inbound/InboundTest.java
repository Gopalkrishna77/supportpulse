package com.supportpulse.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.supportpulse.IntegrationTest;

import jakarta.servlet.http.Cookie;

class InboundTest extends IntegrationTest {

	Cookie admin;
	Cookie agent;
	String care;
	UUID orgId;
	String secret;

	@BeforeEach
	void setUp() throws Exception {
		admin = register("Acme Support", "Ada Admin", "ada@example.test");
		agent = addMember(admin, "Aga Agent", "aga@example.test", "AGENT");
		care = json(postAs(admin, "/api/v1/teams", "{\"name\": \"Customer Care\"}").andReturn(), "$.id");
		putAs(admin, "/api/v1/teams/" + care + "/members", "{\"userIds\": [\"%s\"]}".formatted(user("aga")));
		orgId = jdbc.sql("SELECT id FROM organization").query(UUID.class).single();
		jdbc.sql("UPDATE organization SET email = 'support@acme.example' WHERE id = :id").param("id", orgId).update();
		secret = json(getAs(admin, "/api/v1/inbound").andExpect(status().isOk()).andReturn(), "$.secret");
		putAs(admin, "/api/v1/inbound", "{\"defaultTeamId\": \"%s\"}".formatted(care)).andExpect(status().isOk());
	}

	String user(String name) {
		return jdbc.sql("SELECT id FROM app_user WHERE email = :e").param("e", name + "@example.test").query(String.class).single();
	}

	/** An email as a provider would post it. */
	static String email(String messageId, String from, String subject, String text, String extra) {
		return """
				{"messageId": "%s", "from": {"email": "%s", "name": "Rosa Diaz"}, "subject": "%s", "text": "%s" %s}
				""".formatted(messageId, from, subject, text.replace("\n", "\\n"), extra);
	}

	ResultActions deliver(String body) throws Exception {
		String timestamp = Long.toString(Instant.now().getEpochSecond());
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		return deliver(bytes, timestamp, "sha256=" + InboundService.sign(secret, timestamp, bytes));
	}

	ResultActions deliver(byte[] bytes, String timestamp, String signature) throws Exception {
		var request = post("/api/v1/inbound/email/" + orgId).contentType(MediaType.APPLICATION_JSON).content(bytes);
		if (timestamp != null) {
			request.header("X-SupportPulse-Timestamp", timestamp);
		}
		if (signature != null) {
			request.header("X-SupportPulse-Signature", signature);
		}
		return mvc.perform(request);
	}

	String ticketOf(ResultActions result) throws Exception {
		return json(result.andReturn(), "$.ticketId");
	}

	Map<String, Object> ticket(String id) {
		return jdbc.sql("SELECT * FROM ticket WHERE id = :id").param("id", UUID.fromString(id)).query().singleRow();
	}

	@Test
	void onlyCorrectlySignedRecentEmailsAreAccepted() throws Exception {
		String text = email("<a1@lakeside.example>", "rosa@lakeside.example", "Help", "Hi", "");
		byte[] body = text.getBytes(StandardCharsets.UTF_8);
		String now = Long.toString(Instant.now().getEpochSecond());
		deliver(body, null, null).andExpect(status().isUnauthorized());
		deliver(body, now, "sha256=" + InboundService.sign("not-the-secret-not-the-secret-xx", now, body))
			.andExpect(status().isUnauthorized());
		String old = Long.toString(Instant.now().minusSeconds(600).getEpochSecond());
		deliver(body, old, "sha256=" + InboundService.sign(secret, old, body)).andExpect(status().isUnauthorized());
		// The body can't be changed after signing.
		byte[] changed = email("<a1@lakeside.example>", "rosa@lakeside.example", "Help!", "Hi", "").getBytes(StandardCharsets.UTF_8);
		deliver(changed, now, "sha256=" + InboundService.sign(secret, now, body)).andExpect(status().isUnauthorized());
		assertThat(jdbc.sql("SELECT count(*) FROM inbound_email").query(Integer.class).single()).isZero();

		// Over the limit, even with a right signature.
		byte[] huge = email("<big@lakeside.example>", "rosa@lakeside.example", "Big", "x".repeat(1_100_000), "").getBytes(StandardCharsets.UTF_8);
		deliver(huge, now, "sha256=" + InboundService.sign(secret, now, huge)).andExpect(status().isContentTooLarge());

		// A new secret replaces the old one at once.
		String rotated = json(postAs(admin, "/api/v1/inbound/secret", "").andExpect(status().isOk()).andReturn(), "$.secret");
		assertThat(rotated).isNotEqualTo(secret);
		deliver(text).andExpect(status().isUnauthorized());
		secret = rotated;
		deliver(text).andExpect(status().isAccepted()).andExpect(jsonPath("$.result").value("NEW_TICKET"));
		getAs(agent, "/api/v1/inbound").andExpect(status().isForbidden());
	}

	@Test
	void anEmailFromSomeoneNewStartsATicketOnceAndIsAcknowledged() throws Exception {
		String body = email("<first@lakeside.example>", "Rosa@Lakeside.example", "Fwd: Card declined",
				"My card was declined.\n\nOn Mon, Ada wrote:\n> old", "");
		String id = ticketOf(deliver(body).andExpect(status().isAccepted())
			.andExpect(jsonPath("$.result").value("NEW_TICKET"))
			.andExpect(jsonPath("$.ticketNumber").value("T-1001")));
		Map<String, Object> t = ticket(id);
		assertThat(t.get("channel")).isEqualTo("EMAIL");
		assertThat(t.get("subject")).isEqualTo("Card declined");
		assertThat(t.get("description")).isEqualTo("My card was declined.");
		assertThat(t.get("team_id").toString()).isEqualTo(care);
		assertThat(jdbc.sql("SELECT full_name FROM contact WHERE email = 'rosa@lakeside.example'").query(String.class).single())
			.isEqualTo("Rosa Diaz");
		// The same email again: nothing new, and the provider is told it was a duplicate.
		deliver(body).andExpect(status().isOk()).andExpect(jsonPath("$.duplicate").value(true))
			.andExpect(jsonPath("$.ticketNumber").value("T-1001"));
		assertThat(jdbc.sql("SELECT count(*) FROM ticket").query(Integer.class).single()).isEqualTo(1);

		Map<String, Object> ack = jdbc.sql("""
				SELECT subject, auto_submitted, message_id, in_reply_to, reply_to, ticket_id FROM email_message
				WHERE kind = 'TICKET_RECEIVED'
				""").query().singleRow();
		assertThat(ack.get("subject")).isEqualTo("[T-1001] Card declined");
		assertThat(ack.get("auto_submitted")).isEqualTo(true);
		assertThat(ack.get("in_reply_to")).isEqualTo("<first@lakeside.example>");
		assertThat(ack.get("reply_to")).isEqualTo("support@acme.example");
		assertThat((String) ack.get("message_id")).startsWith("<").endsWith(">");
		assertThat(ack.get("ticket_id").toString()).isEqualTo(id);
	}

	@Test
	void repliesThreadByNumberOrByHeadersButOnlyFromTheRequester() throws Exception {
		String id = ticketOf(deliver(email("<t1@lakeside.example>", "rosa@lakeside.example", "Card declined", "Hi", "")));
		// The agent asks a question and waits.
		mvc.perform(multipart("/api/v1/tickets/" + id + "/messages").param("visibility", "PUBLIC")
			.param("body", "Which card?").param("afterStatus", "PENDING").with(csrf()).cookie(agent))
			.andExpect(status().isCreated());
		Map<String, Object> reply = jdbc.sql("SELECT message_id, in_reply_to, references_header FROM email_message WHERE kind = 'TICKET_REPLY'")
			.query().singleRow();
		assertThat(reply.get("in_reply_to")).isEqualTo("<t1@lakeside.example>");
		assertThat((String) reply.get("references_header")).contains("<t1@lakeside.example>");

		// By the number in the subject.
		deliver(email("<t2@lakeside.example>", "rosa@lakeside.example", "Re: [T-1001] Card declined", "The Visa one.", ""))
			.andExpect(jsonPath("$.result").value("ADDED"));
		assertThat(ticket(id).get("status")).isEqualTo("OPEN");
		// By In-Reply-To, with the subject changed and no number.
		deliver(email("<t3@lakeside.example>", "rosa@lakeside.example", "one more thing", "Also the Amex.",
				", \"inReplyTo\": \"%s\"".formatted(reply.get("message_id"))))
			.andExpect(jsonPath("$.result").value("ADDED"))
			.andExpect(jsonPath("$.ticketNumber").value("T-1001"));
		getAs(agent, "/api/v1/tickets/" + id)
			.andExpect(jsonPath("$.conversation[*].body", hasItem("Also the Amex.")))
			.andExpect(jsonPath("$.conversation[-1].body").value("Also the Amex."))
			.andExpect(jsonPath("$.conversation[-1].viaEmail").value(true))
			.andExpect(jsonPath("$.conversation[1].viaEmail").value(false));

		// Someone else using the number doesn't get into the ticket.
		deliver(email("<x1@other.example>", "mallory@other.example", "Re: [T-1001] Card declined", "Let me in", ""))
			.andExpect(jsonPath("$.result").value("NEW_TICKET"))
			.andExpect(jsonPath("$.ticketNumber").value("T-1002"))
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("isn't from that ticket's requester")));
	}

	@Test
	void aReplyToAClosedTicketStartsAFollowUp() throws Exception {
		String id = ticketOf(deliver(email("<c1@lakeside.example>", "rosa@lakeside.example", "Card declined", "Hi", "")));
		jdbc.sql("UPDATE ticket SET status = 'CLOSED', resolved_at = now(), closed_at = now() WHERE id = :id").param("id", UUID.fromString(id)).update();
		String followUp = ticketOf(deliver(email("<c2@lakeside.example>", "rosa@lakeside.example", "Re: [T-1001] Card declined",
				"It happened again.", "")).andExpect(jsonPath("$.result").value("FOLLOW_UP")));
		assertThat(ticket(followUp).get("follow_up_of_id").toString()).isEqualTo(id);
		getAs(agent, "/api/v1/tickets/" + followUp).andExpect(jsonPath("$.followUpOf.name").value("T-1001"));
		getAs(agent, "/api/v1/tickets/" + id).andExpect(jsonPath("$.followUps[0].name").value("T-1002"));
		assertThat(jdbc.sql("SELECT body_text FROM email_message WHERE kind = 'TICKET_RECEIVED' ORDER BY created_at DESC LIMIT 1")
			.query(String.class).single()).contains("Your earlier request T-1001 was closed");
	}

	@Test
	void automaticRepliesAreNotedWithoutReopeningOrReachingTheCustomer() throws Exception {
		String id = ticketOf(deliver(email("<o1@lakeside.example>", "rosa@lakeside.example", "Card declined", "Hi", "")));
		jdbc.sql("UPDATE ticket SET status = 'PENDING' WHERE id = :id").param("id", UUID.fromString(id)).update();
		deliver(email("<o2@lakeside.example>", "rosa@lakeside.example", "Out of office: [T-1001] Card declined",
				"Back on Monday.", "")).andExpect(jsonPath("$.result").value("AUTO_REPLY"));
		assertThat(ticket(id).get("status")).isEqualTo("PENDING");
		assertThat(jdbc.sql("SELECT visibility || ' ' || author_kind FROM ticket_message").query(String.class).single())
			.isEqualTo("INTERNAL SYSTEM");
		// A bounce that matches nothing creates nothing.
		deliver(email("<b1@mail.example>", "mailer-daemon@mail.example", "Undeliverable: hello", "No such user", ""))
			.andExpect(jsonPath("$.result").value("AUTO_REPLY"))
			.andExpect(jsonPath("$.ticketId").doesNotExist());
		assertThat(jdbc.sql("SELECT count(*) FROM ticket").query(Integer.class).single()).isEqualTo(1);
		// Our own address can't start a loop.
		deliver(email("<self@acme.example>", "support@acme.example", "Hello", "Hi", ""))
			.andExpect(jsonPath("$.result").value("IGNORED"));
	}

	@Test
	void htmlEmailsAndAttachmentsAreCheckedLikeUploads() throws Exception {
		String pdf = Base64.getEncoder().encodeToString("%PDF-1.4\nreceipt".getBytes(StandardCharsets.UTF_8));
		String exe = Base64.getEncoder().encodeToString(new byte[] { 'M', 'Z', 1, 2, 3 });
		String id = ticketOf(deliver("""
				{"messageId": "<h1@lakeside.example>", "from": {"email": "rosa@lakeside.example"}, "subject": "Receipt",
				 "html": "<p>Here is the <b>receipt</b>.</p>",
				 "attachments": [{"fileName": "receipt.pdf", "contentBase64": "%s"}, {"fileName": "tool.exe", "contentBase64": "%s"}]}
				""".formatted(pdf, exe)).andExpect(jsonPath("$.result").value("NEW_TICKET")));
		assertThat(ticket(id).get("description")).isEqualTo("Here is the receipt.");
		assertThat(jdbc.sql("SELECT file_name FROM attachment").query(String.class).list()).containsExactly("receipt.pdf");
		assertThat(jdbc.sql("SELECT body FROM ticket_message WHERE author_kind = 'SYSTEM'").query(String.class).single())
			.startsWith("Attachments left out of the email:\n- tool.exe:");
		// No name given: the contact is named after the address.
		assertThat(jdbc.sql("SELECT full_name FROM contact").query(String.class).single()).isEqualTo("rosa");
	}

	@Test
	void theSimulatedInboxUsesTheSamePipeline() throws Exception {
		String result = postAs(admin, "/api/v1/inbound/simulate", """
				{"fromName": "Noah Fischer", "fromEmail": "noah@brightsmiles.example", "subject": "Importing patients",
				 "text": "Can we import from a spreadsheet?"}
				""").andExpect(status().isAccepted())
			.andExpect(jsonPath("$.result").value("NEW_TICKET"))
			.andReturn().getResponse().getContentAsString();
		String messageId = com.jayway.jsonpath.JsonPath.read(result, "$.messageId");
		String ticket = com.jayway.jsonpath.JsonPath.read(result, "$.ticketId");
		// Sending the same email again shows the duplicate guard.
		postAs(admin, "/api/v1/inbound/simulate", """
				{"fromEmail": "noah@brightsmiles.example", "text": "x", "resendMessageId": "%s"}
				""".formatted(messageId)).andExpect(status().isOk()).andExpect(jsonPath("$.duplicate").value(true));
		// A reply to the ticket, threaded by headers only.
		postAs(admin, "/api/v1/inbound/simulate", """
				{"fromEmail": "noah@brightsmiles.example", "text": "About 900 patients.", "replyToTicketId": "%s",
				 "keepNumberInSubject": false}
				""".formatted(ticket)).andExpect(jsonPath("$.result").value("ADDED"));
		getAs(admin, "/api/v1/inbound").andExpect(jsonPath("$.emails.length()").value(2))
			.andExpect(jsonPath("$.emails[0].source").value("SIMULATED"))
			.andExpect(jsonPath("$.webhookUrl").value("http://localhost/api/v1/inbound/email/" + orgId));
		postAs(agent, "/api/v1/inbound/simulate", "{\"fromEmail\": \"a@b.example\", \"text\": \"x\"}")
			.andExpect(status().isForbidden());
	}

	@Test
	void theSameEmailDeliveredTwiceAtOnceIsKeptOnce() throws Exception {
		String body = email("<twin@lakeside.example>", "rosa@lakeside.example", "Card declined", "Hi", "");
		try (var pool = java.util.concurrent.Executors.newFixedThreadPool(4)) {
			List<java.util.concurrent.Callable<Integer>> calls = java.util.Collections.nCopies(4,
					() -> deliver(body).andReturn().getResponse().getStatus());
			List<Integer> answers = new ArrayList<>();
			for (var f : pool.invokeAll(calls)) {
				answers.add(f.get());
			}
			assertThat(answers).containsExactlyInAnyOrder(202, 200, 200, 200);
		}
		assertThat(jdbc.sql("SELECT count(*) FROM ticket").query(Integer.class).single()).isEqualTo(1);
		assertThat(jdbc.sql("SELECT count(*) FROM email_message WHERE kind = 'TICKET_RECEIVED'").query(Integer.class).single())
			.isEqualTo(1);
	}
}
