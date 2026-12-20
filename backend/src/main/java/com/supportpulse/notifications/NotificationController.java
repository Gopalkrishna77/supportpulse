package com.supportpulse.notifications;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.supportpulse.identity.CurrentMember;
import com.supportpulse.notifications.NotificationService.Kind;
import com.supportpulse.shared.ApiException;

/** The signed-in person's own notifications and how they want to receive them. */
@RestController
class NotificationController {

	record Item(UUID id, String kind, UUID ticketId, String title, String body, Instant createdAt, boolean read) {
	}

	record Inbox(List<Item> items, long unread) {
	}

	record Setting(String kind, boolean inApp, boolean byEmail) {
	}

	record Settings(@NotNull @Size(max = 10) List<Setting> settings) {
	}

	private final JdbcClient jdbc;

	NotificationController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@GetMapping("/api/v1/notifications")
	Inbox inbox(CurrentMember member) {
		member.requireStaff();
		List<Item> items = jdbc.sql("""
				SELECT id, kind, ticket_id, title, body, created_at, read_at IS NOT NULL AS read FROM notification
				WHERE organization_id = :org AND user_id = :me ORDER BY created_at DESC, id LIMIT 50
				""").param("org", member.organizationId()).param("me", member.userId())
			.query((rs, n) -> new Item(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
					rs.getString(4), rs.getString(5), rs.getTimestamp(6).toInstant(), rs.getBoolean(7)))
			.list();
		long unread = jdbc.sql("""
				SELECT count(*) FROM notification WHERE organization_id = :org AND user_id = :me AND read_at IS NULL
				""").param("org", member.organizationId()).param("me", member.userId()).query(Long.class).single();
		return new Inbox(items, unread);
	}

	@PostMapping("/api/v1/notifications/{id}/read")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void read(CurrentMember member, @PathVariable UUID id) {
		member.requireStaff();
		int rows = jdbc.sql("""
				UPDATE notification SET read_at = coalesce(read_at, :now)
				WHERE id = :id AND organization_id = :org AND user_id = :me
				""").param("now", Timestamp.from(Instant.now())).param("id", id).param("org", member.organizationId())
			.param("me", member.userId()).update();
		if (rows == 0) {
			throw ApiException.notFound("Notification");
		}
	}

	@PostMapping("/api/v1/notifications/read-all")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void readAll(CurrentMember member) {
		member.requireStaff();
		jdbc.sql("""
				UPDATE notification SET read_at = :now WHERE organization_id = :org AND user_id = :me AND read_at IS NULL
				""").param("now", Timestamp.from(Instant.now())).param("org", member.organizationId())
			.param("me", member.userId()).update();
	}

	@GetMapping("/api/v1/notifications/settings")
	Settings settings(CurrentMember member) {
		member.requireStaff();
		Map<String, Setting> stored = new HashMap<>();
		jdbc.sql("""
				SELECT kind, in_app, by_email FROM notification_setting WHERE organization_id = :org AND user_id = :me
				""").param("org", member.organizationId()).param("me", member.userId())
			.query((rs, n) -> stored.put(rs.getString(1), new Setting(rs.getString(1), rs.getBoolean(2), rs.getBoolean(3))))
			.list();
		List<Setting> out = new ArrayList<>();
		for (Kind kind : Kind.values()) {
			out.add(stored.getOrDefault(kind.name(),
					new Setting(kind.name(), true, NotificationService.EMAIL_BY_DEFAULT.contains(kind))));
		}
		return new Settings(out);
	}

	@PutMapping("/api/v1/notifications/settings")
	@Transactional
	Settings saveSettings(CurrentMember member, @Valid @RequestBody Settings body) {
		member.requireStaff();
		for (Setting s : body.settings()) {
			try {
				Kind.valueOf(s.kind());
			}
			catch (IllegalArgumentException | NullPointerException ex) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_kind", "settings", "Unknown notification kind.");
			}
			jdbc.sql("""
					INSERT INTO notification_setting (organization_id, user_id, kind, in_app, by_email)
					VALUES (:org, :me, :kind, :app, :email)
					ON CONFLICT (organization_id, user_id, kind) DO UPDATE SET in_app = :app, by_email = :email
					""").param("org", member.organizationId()).param("me", member.userId()).param("kind", s.kind())
				.param("app", s.inApp()).param("email", s.byEmail()).update();
		}
		return settings(member);
	}
}
