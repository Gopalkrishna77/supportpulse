package com.supportpulse.tickets;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reads a ticket's conversation: the customer's opening message, then every message, including
 * those of tickets merged into it. With {@code publicOnly} it returns only what customers may see,
 * which is the only way the customer portal reads a conversation.
 */
@Component
public class ConversationQueries {

	public record File(UUID id, String name, String contentType, int sizeBytes) {
	}

	/** How the email carrying a public reply is getting on. Empty for internal notes and customer messages. */
	public record Delivery(String status, String to, int attempts, String lastError, Instant sentAt) {
	}

	public record FromTicket(UUID id, String number) {
	}

	public record Item(String id, long seq, String kind, String visibility, String authorKind, String authorName,
			String body, Instant at, List<File> files, Delivery delivery, FromTicket fromTicket, boolean viaEmail) {
	}

	private final JdbcClient jdbc;

	ConversationQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public List<Item> conversation(UUID ticketId, boolean publicOnly) {
		return conversation(ticketId, publicOnly, null);
	}

	/**
	 * With {@code requesterId}, merged tickets count only if that person raised them, so a customer
	 * never reads another customer's request that staff merged into theirs.
	 */
	public List<Item> conversation(UUID ticketId, boolean publicOnly, UUID requesterId) {
		// This ticket and every ticket merged into it, however many steps back.
		Map<UUID, String> family = new LinkedHashMap<>();
		jdbc.sql("""
				WITH RECURSIVE family AS (
				    SELECT id, number FROM ticket WHERE id = :id
				    UNION SELECT t.id, t.number FROM ticket t JOIN family f ON t.merged_into_id = f.id
				    WHERE CAST(:requester AS uuid) IS NULL OR t.requester_id = :requester
				)
				SELECT id, number FROM family
				""").param("id", ticketId).param("requester", requesterId).query((rs, n) -> family.put(rs.getObject(1, UUID.class), rs.getString(2))).list();

		Map<UUID, List<File>> files = new LinkedHashMap<>();
		Map<UUID, List<File>> openingFiles = new LinkedHashMap<>();
		jdbc.sql("""
				SELECT a.message_id, a.ticket_id, a.id, a.file_name, a.content_type, a.size_bytes FROM attachment a
				LEFT JOIN ticket_message m ON m.id = a.message_id
				WHERE a.ticket_id IN (:ids) AND (:publicOnly = false OR m.id IS NULL OR m.visibility = 'PUBLIC')
				ORDER BY a.created_at, a.file_name
				""")
			.param("ids", family.keySet())
			.param("publicOnly", publicOnly)
			.query((rs, n) -> {
				UUID message = rs.getObject(1, UUID.class);
				File file = new File(rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5), rs.getInt(6));
				return (message == null ? openingFiles.computeIfAbsent(rs.getObject(2, UUID.class), k -> new ArrayList<>())
						: files.computeIfAbsent(message, k -> new ArrayList<>())).add(file);
			})
			.list();

		List<Item> items = new ArrayList<>();
		jdbc.sql("""
				SELECT t.id, t.description, t.created_at, k.full_name, t.channel = 'EMAIL'
				FROM ticket t JOIN contact k ON k.id = t.requester_id
				WHERE t.id IN (:ids)
				""")
			.param("ids", family.keySet())
			.query((rs, n) -> {
				UUID id = rs.getObject(1, UUID.class);
				return items.add(new Item("opening-" + id, 0, "OPENING", "PUBLIC", "CUSTOMER", rs.getString(4),
						rs.getString(2), rs.getTimestamp(3).toInstant(), openingFiles.getOrDefault(id, List.of()), null,
						from(id, ticketId, family), rs.getBoolean(5)));
			})
			.list();


		jdbc.sql("""
				SELECT m.id, m.seq, m.ticket_id, m.visibility, m.author_kind, m.body, m.created_at,
				       coalesce(u.full_name, k.full_name) AS author, e.status, e.to_address, e.attempts, e.last_error, e.sent_at,
				       m.inbound_email_id IS NOT NULL AND m.author_kind = 'CUSTOMER' AS via_email
				FROM ticket_message m
				LEFT JOIN app_user u ON u.id = m.author_user_id
				LEFT JOIN contact k ON k.id = m.author_contact_id
				LEFT JOIN email_message e ON e.id = m.email_message_id
				WHERE m.ticket_id IN (:ids) AND (:publicOnly = false OR m.visibility = 'PUBLIC')
				""")
			.param("ids", family.keySet())
			.param("publicOnly", publicOnly)
			.query((rs, n) -> {
				UUID id = rs.getObject("id", UUID.class);
				String status = rs.getString("status");
				// Delivery details are for staff; customers just see the reply.
				Delivery delivery = status == null || publicOnly ? null
						: new Delivery(status, rs.getString("to_address"), rs.getInt("attempts"), rs.getString("last_error"),
								rs.getTimestamp("sent_at") == null ? null : rs.getTimestamp("sent_at").toInstant());
				return items.add(new Item(id.toString(), rs.getLong("seq"), "MESSAGE", rs.getString("visibility"),
						rs.getString("author_kind"), rs.getString("author"), rs.getString("body"),
						rs.getTimestamp("created_at").toInstant(), files.getOrDefault(id, List.of()), delivery,
						from(rs.getObject("ticket_id", UUID.class), ticketId, family), rs.getBoolean("via_email")));
			})
			.list();
		items.sort(Comparator.comparing(Item::at).thenComparing(Item::seq));
		return items;
	}

	/** The latest message number, so an agent's reply can say whether others wrote in the meantime. */
	public long lastSeq(UUID ticketId) {
		return jdbc.sql("SELECT coalesce(max(seq), 0) FROM ticket_message WHERE ticket_id = :id")
			.param("id", ticketId)
			.query(Long.class)
			.single();
	}

	private static FromTicket from(UUID id, UUID ticketId, Map<UUID, String> family) {
		return id.equals(ticketId) ? null : new FromTicket(id, family.get(id));
	}
}
