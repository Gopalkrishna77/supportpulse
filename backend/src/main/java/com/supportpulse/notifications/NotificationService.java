package com.supportpulse.notifications;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.mail.MailOutbox;

/**
 * Notifications for support staff: in the app, and by email for the kinds a person chose.
 * Customers are never notified here; what they receive is in the ticket emails.
 */
@Service
public class NotificationService {

	public enum Kind {
		ASSIGNED, CUSTOMER_REPLIED, SLA_WARNING, SLA_BREACHED, ESCALATED
	}

	/** By email unless someone turns it off; the rest are in the app only. */
	static final Set<Kind> EMAIL_BY_DEFAULT = Set.of(Kind.ASSIGNED, Kind.SLA_BREACHED, Kind.ESCALATED);

	private final JdbcClient jdbc;
	private final MailOutbox mail;
	private final String webOrigin;

	NotificationService(JdbcClient jdbc, MailOutbox mail, @Value("${app.web-origin}") String webOrigin) {
		this.jdbc = jdbc;
		this.mail = mail;
		this.webOrigin = webOrigin;
	}

	/**
	 * Notifies each person, as they asked. People who are no longer active staff are skipped, and
	 * {@code except} (usually whoever caused it) never notifies themselves.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void notify(UUID organizationId, Collection<UUID> userIds, UUID except, Kind kind, UUID ticketId,
			String title, String body, Instant at) {
		Set<UUID> people = new LinkedHashSet<>(userIds);
		if (except != null) {
			people.remove(except);
		}
		if (people.isEmpty()) {
			return;
		}
		List<Map<String, Object>> recipients = jdbc.sql("""
				SELECT u.id, u.email, coalesce(s.in_app, true) AS in_app,
				       coalesce(s.by_email, :emailDefault) AS by_email
				FROM membership m JOIN app_user u ON u.id = m.user_id
				LEFT JOIN notification_setting s ON s.organization_id = m.organization_id AND s.user_id = m.user_id
				     AND s.kind = :kind
				WHERE m.organization_id = :org AND m.user_id IN (:people) AND m.status = 'ACTIVE' AND m.role <> 'CUSTOMER'
				""")
			.param("org", organizationId)
			.param("people", people)
			.param("kind", kind.name())
			.param("emailDefault", EMAIL_BY_DEFAULT.contains(kind))
			.query()
			.listOfRows();
		for (Map<String, Object> r : recipients) {
			if ((Boolean) r.get("in_app")) {
				jdbc.sql("""
						INSERT INTO notification (id, organization_id, user_id, kind, ticket_id, title, body, created_at)
						VALUES (:id, :org, :user, :kind, :ticket, :title, :body, :at)
						""")
					.param("id", UUID.randomUUID())
					.param("org", organizationId)
					.param("user", r.get("id"))
					.param("kind", kind.name())
					.param("ticket", ticketId)
					.param("title", cut(title, 200))
					.param("body", body == null ? null : cut(body, 1000))
					.param("at", Timestamp.from(at))
					.update();
			}
			if ((Boolean) r.get("by_email")) {
				mail.enqueue(organizationId, "NOTIFICATION", (String) r.get("email"), cut(title, 200),
						(body == null ? "" : body + "\n\n") + "Open the ticket: " + webOrigin + "/tickets/" + ticketId
								+ "\n\nChange which emails you get under Notification settings.");
			}
		}
	}

	/** The team leads and admins on a team: who hears about tickets nobody is assigned to. */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<UUID> leadsOf(UUID teamId) {
		if (teamId == null) {
			return List.of();
		}
		return jdbc.sql("""
				SELECT tm.user_id FROM team_member tm
				JOIN membership m ON m.user_id = tm.user_id AND m.organization_id = tm.organization_id
				WHERE tm.team_id = :team AND m.role IN ('TEAM_LEAD', 'ADMIN') AND m.status = 'ACTIVE'
				""").param("team", teamId).query(UUID.class).list();
	}

	private static String cut(String text, int max) {
		return text.length() <= max ? text : text.substring(0, max - 1) + "…";
	}
}
