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
	private final CategoryController categories;
	private final JdbcClient jdbc;

	DemoTickets(TicketService tickets, CategoryController categories, JdbcClient jdbc) {
		this.tickets = tickets;
		this.categories = categories;
		this.jdbc = jdbc;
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
