package com.supportpulse.tickets;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.supportpulse.identity.CurrentMember;

/**
 * Builds the demo's categories and tickets through the normal rules. Each step happens at a time
 * in the past, so the queues and history look like a few weeks of real work; nothing is edited
 * afterwards, because a ticket's history can't be changed.
 */
@Component
public class DemoTickets {

	private final TicketService tickets;
	private final ConversationService conversation;
	private final CategoryController categories;
	private final SavedReplyController savedReplies;
	private final JdbcClient jdbc;

	private final ClassificationController classification;

	DemoTickets(TicketService tickets, ConversationService conversation, CategoryController categories,
			SavedReplyController savedReplies, ClassificationController classification, JdbcClient jdbc) {
		this.classification = classification;
		this.tickets = tickets;
		this.conversation = conversation;
		this.categories = categories;
		this.savedReplies = savedReplies;
		this.jdbc = jdbc;
	}

	/**
	 * A reply or internal note written at {@code at}. The email a reply sends is dated to match;
	 * in a demo it is only ever captured, never sent.
	 */
	public void reply(CurrentMember member, Instant at, UUID ticket, boolean internal, String body, String afterStatus) {
		conversation.reply(member, ticket, internal ? "INTERNAL" : "PUBLIC", body, afterStatus, List.of(), null, at);
		jdbc.sql("""
				UPDATE email_message SET created_at = :at WHERE id = (SELECT email_message_id FROM ticket_message
				    WHERE ticket_id = :ticket ORDER BY seq DESC LIMIT 1)
				""").param("at", java.sql.Timestamp.from(at)).param("ticket", ticket).update();
	}

	public void customerReply(CurrentMember member, Instant at, UUID ticket, UUID contact, String body) {
		conversation.addCustomerMessage(member.organizationId(), ticket, contact, body, List.of(), at);
	}

	/** A customer's rating of a resolved ticket, given at {@code at}. */
	public void rating(CurrentMember member, Instant at, UUID ticket, UUID contact, String score, String comment) {
		jdbc.sql("""
				INSERT INTO satisfaction (ticket_id, organization_id, contact_id, score, comment, created_at)
				VALUES (:ticket, :org, :contact, :score, :comment, :at)
				""").param("ticket", ticket).param("org", member.organizationId()).param("contact", contact)
			.param("score", score).param("comment", comment).param("at", java.sql.Timestamp.from(at)).update();
	}

	public void savedReply(CurrentMember lead, String title, String body) {
		savedReplies.create(lead, new SavedReplyController.SavedReplyRequest(title, body, true));
	}

	public void classificationRule(CurrentMember lead, String name, List<String> words, UUID category, String priority,
			List<String> tags) {
		classification.create(lead, new ClassificationController.RuleRequest(name, words, category, priority, tags, true));
	}

	public UUID category(CurrentMember admin, String name, UUID team) {
		return categories.create(admin, new CategoryController.CategoryRequest(name, team)).id();
	}

	public UUID ticket(CurrentMember creator, Instant at, String subject, String description, UUID requester,
			UUID category, String priority, UUID assignee, List<String> tags) {
		return tickets.create(creator, new TicketController.CreateRequest(subject, description, requester, null, null,
				category, priority, null, assignee, tags, UUID.randomUUID().toString()), at);
	}

	public void status(CurrentMember member, Instant at, UUID ticket, String status) {
		tickets.change(member, ticket,
				new TicketController.ChangeRequest(version(ticket), null, status, null, null, null, null), at);
	}

	public void priority(CurrentMember member, Instant at, UUID ticket, String priority) {
		tickets.change(member, ticket,
				new TicketController.ChangeRequest(version(ticket), null, null, priority, null, null, null), at);
	}

	public void assign(CurrentMember member, Instant at, UUID ticket, UUID assignee) {
		tickets.assign(member, ticket, assignee, version(ticket), at);
	}

	private int version(UUID ticket) {
		return jdbc.sql("SELECT version FROM ticket WHERE id = :id").param("id", ticket).query(Integer.class).single();
	}
}
