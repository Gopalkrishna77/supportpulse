package com.supportpulse.knowledge;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.Permission;
import com.supportpulse.shared.ApiException;
import com.supportpulse.shared.Text;

/**
 * Knowledge base articles for staff. Everyone who works tickets writes and edits drafts; team
 * leads and admins publish them. Customers read only what was published, so editing a live
 * article changes nothing for them until it is published again.
 */
@RestController
class ArticleController {

	record ArticleRequest(
			@NotBlank(message = "Enter a title.") @Size(max = 150, message = "Use 150 characters or fewer.") String title,
			@NotBlank(message = "Write the article.") @Size(max = 50_000, message = "Use 50,000 characters or fewer.") String body,
			UUID categoryId, Integer version) {
	}

	record VersionRequest(@NotNull Integer version) {
	}

	/** {@code state} is DRAFT, PUBLISHED, or CHANGED: live, with edits customers don't see yet. */
	record ArticleRow(UUID id, String title, String category, String state, Instant updatedAt, String updatedBy,
			long helpful, long notHelpful) {
	}

	record Articles(List<ArticleRow> items, boolean canWrite) {
	}

	record PublishedVersion(int number, String title, String publishedBy, Instant publishedAt, boolean live) {
	}

	record ArticleView(UUID id, String title, String body, UUID categoryId, String category, String state, int version,
			Instant updatedAt, String updatedBy, long helpful, long notHelpful, List<PublishedVersion> versions,
			boolean canEdit, boolean canPublish, boolean canDelete) {
	}

	record Suggestion(UUID id, String title, String summary, String text) {
	}

	private static final String ROWS = """
			SELECT a.id, a.title, a.body, a.category_id, c.name AS category, a.version, a.updated_at, u.full_name AS updated_by,
			       CASE WHEN v.number IS NULL THEN 'DRAFT'
			            WHEN (a.title, a.body) = (v.title, v.body) AND a.category_id IS NOT DISTINCT FROM v.category_id
			              THEN 'PUBLISHED'
			            ELSE 'CHANGED' END AS state,
			       (SELECT count(*) FROM article_feedback f WHERE f.article_id = a.id AND f.helpful) AS helpful,
			       (SELECT count(*) FROM article_feedback f WHERE f.article_id = a.id AND NOT f.helpful) AS not_helpful
			FROM article a JOIN app_user u ON u.id = a.updated_by
			LEFT JOIN ticket_category c ON c.id = a.category_id
			LEFT JOIN article_version v ON v.article_id = a.id AND v.number = a.published_number
			WHERE a.organization_id = :org
			""";

	private final JdbcClient jdbc;
	private final AuditLog audit;
	private final ArticleSearch search;

	ArticleController(JdbcClient jdbc, AuditLog audit, ArticleSearch search) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.search = search;
	}

	/** Drafts and published articles, newest change first. Searches the working copy. */
	@GetMapping("/api/v1/articles")
	@Transactional(readOnly = true)
	Articles list(CurrentMember member, @RequestParam(defaultValue = "") String q) {
		member.requireStaff();
		return new Articles(jdbc.sql(ROWS + """
				  AND (:pattern = '%%' OR lower(a.title) LIKE :pattern ESCAPE '\\' OR lower(a.body) LIKE :pattern ESCAPE '\\')
				ORDER BY a.updated_at DESC, a.id LIMIT 200
				""")
			.param("org", member.organizationId())
			.param("pattern", Text.likePattern(q))
			.query((rs, n) -> new ArticleRow(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("category"),
					rs.getString("state"), rs.getTimestamp("updated_at").toInstant(), rs.getString("updated_by"),
					rs.getLong("helpful"), rs.getLong("not_helpful")))
			.list(), member.can(Permission.WRITE_ARTICLES));
	}

	@GetMapping("/api/v1/articles/{id}")
	@Transactional(readOnly = true)
	ArticleView get(CurrentMember member, @PathVariable UUID id) {
		member.requireStaff();
		List<PublishedVersion> versions = jdbc.sql("""
				SELECT v.number, v.title, u.full_name, v.published_at, coalesce(v.number = a.published_number, false)
				FROM article_version v JOIN article a ON a.id = v.article_id JOIN app_user u ON u.id = v.published_by
				WHERE v.article_id = :id AND v.organization_id = :org ORDER BY v.number DESC
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query((rs, n) -> new PublishedVersion(rs.getInt(1), rs.getString(2), rs.getString(3),
					rs.getTimestamp(4).toInstant(), rs.getBoolean(5)))
			.list();
		return jdbc.sql(ROWS + " AND a.id = :id")
			.param("org", member.organizationId())
			.param("id", id)
			.query((rs, n) -> new ArticleView(id, rs.getString("title"), rs.getString("body"),
					rs.getObject("category_id", UUID.class), rs.getString("category"), rs.getString("state"),
					rs.getInt("version"), rs.getTimestamp("updated_at").toInstant(), rs.getString("updated_by"),
					rs.getLong("helpful"), rs.getLong("not_helpful"), versions, member.can(Permission.WRITE_ARTICLES),
					member.can(Permission.PUBLISH_ARTICLES),
					versions.isEmpty() && member.can(Permission.WRITE_ARTICLES)))
			.optional()
			.orElseThrow(() -> ApiException.notFound("Article"));
	}

	@PostMapping("/api/v1/articles")
	@ResponseStatus(HttpStatus.CREATED)
	@Transactional
	ArticleView create(CurrentMember member, @Valid @RequestBody ArticleRequest body) {
		return create(member, body, Instant.now());
	}

	ArticleView create(CurrentMember member, ArticleRequest body, Instant now) {
		member.require(Permission.WRITE_ARTICLES);
		checkCategory(member, body.categoryId(), null);
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO article (id, organization_id, title, body, category_id, created_by, updated_by, created_at, updated_at)
				VALUES (:id, :org, :title, :body, :category, :me, :me, :now, :now)
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.param("title", body.title().strip())
			.param("body", body.body().strip())
			.param("category", body.categoryId())
			.param("me", member.userId())
			.param("now", Timestamp.from(now))
			.update();
		audit.record(member.organizationId(), member.userId(), "article.created", "article", id,
				Map.of("title", body.title().strip()));
		return get(member, id);
	}

	/** Saves the working copy. Customers see no change until it is published. */
	@PutMapping("/api/v1/articles/{id}")
	@Transactional
	ArticleView update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody ArticleRequest body) {
		return update(member, id, body, Instant.now());
	}

	ArticleView update(CurrentMember member, UUID id, ArticleRequest body, Instant now) {
		member.require(Permission.WRITE_ARTICLES);
		Map<String, Object> before = lock(member, id, body.version());
		checkCategory(member, body.categoryId(), (UUID) before.get("category_id"));
		jdbc.sql("""
				UPDATE article SET title = :title, body = :body, category_id = :category, updated_by = :me, updated_at = :now,
				       version = version + 1
				WHERE id = :id
				""")
			.param("title", body.title().strip())
			.param("body", body.body().strip())
			.param("category", body.categoryId())
			.param("me", member.userId())
			.param("now", Timestamp.from(now))
			.param("id", id)
			.update();
		return get(member, id);
	}

	@PostMapping("/api/v1/articles/{id}/publish")
	@Transactional
	ArticleView publish(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody VersionRequest body) {
		return publish(member, id, body.version(), Instant.now());
	}

	ArticleView publish(CurrentMember member, UUID id, Integer version, Instant now) {
		member.require(Permission.PUBLISH_ARTICLES);
		Map<String, Object> a = lock(member, id, version);
		if (get(member, id).state().equals("PUBLISHED")) {
			throw ApiException.conflict("nothing_to_publish", "This is already what customers see.");
		}
		int number = jdbc.sql("""
				INSERT INTO article_version (organization_id, article_id, number, title, body, category_id, published_by,
				                             published_at)
				SELECT organization_id, id, (SELECT coalesce(max(number), 0) + 1 FROM article_version WHERE article_id = :id),
				       title, body, category_id, :me, :now
				FROM article WHERE id = :id RETURNING number
				""").param("id", id).param("me", member.userId()).param("now", Timestamp.from(now)).query(Integer.class).single();
		jdbc.sql("UPDATE article SET published_number = :number, version = version + 1 WHERE id = :id")
			.param("number", number)
			.param("id", id)
			.update();
		audit.record(member.organizationId(), member.userId(), "article.published", "article", id,
				Map.of("title", a.get("title"), "number", number));
		return get(member, id);
	}

	/** Takes the article out of the help centre at once. The draft and its published versions stay. */
	@PostMapping("/api/v1/articles/{id}/unpublish")
	@Transactional
	ArticleView unpublish(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody VersionRequest body) {
		member.require(Permission.PUBLISH_ARTICLES);
		Map<String, Object> a = lock(member, id, body.version());
		if (a.get("published_number") != null) {
			jdbc.sql("UPDATE article SET published_number = NULL, version = version + 1 WHERE id = :id").param("id", id).update();
			audit.record(member.organizationId(), member.userId(), "article.unpublished", "article", id,
					Map.of("title", a.get("title")));
		}
		return get(member, id);
	}

	/** Only a draft that was never published: what customers once read is kept. */
	@DeleteMapping("/api/v1/articles/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void delete(CurrentMember member, @PathVariable UUID id) {
		member.require(Permission.WRITE_ARTICLES);
		Map<String, Object> a = lock(member, id, null);
		if (!get(member, id).versions().isEmpty()) {
			throw ApiException.conflict("was_published",
					"This article has been published, so its history is kept. Take it down instead.");
		}
		jdbc.sql("DELETE FROM article WHERE id = :id").param("id", id).update();
		audit.record(member.organizationId(), member.userId(), "article.deleted", "article", id,
				Map.of("title", a.get("title")));
	}

	/** Published articles about a ticket, with their text ready to put in a reply. */
	@GetMapping("/api/v1/tickets/{id}/suggested-articles")
	@Transactional(readOnly = true)
	List<Suggestion> forTicket(CurrentMember member, @PathVariable UUID id) {
		member.requireStaff();
		String text = jdbc.sql("SELECT subject || ' ' || description FROM ticket WHERE id = :id AND organization_id = :org")
			.param("id", id)
			.param("org", member.organizationId())
			.query(String.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("Ticket"));
		return search.suggest(member.organizationId(), text, 3)
			.stream()
			.map(h -> new Suggestion(h.id(), h.title(), h.summary(),
					ArticleSearch.plain(search.published(member.organizationId(), h.id()).body())))
			.toList();
	}

	private Map<String, Object> lock(CurrentMember member, UUID id, Integer version) {
		Map<String, Object> a = jdbc.sql("""
				SELECT title, category_id, published_number, version FROM article WHERE id = :id AND organization_id = :org FOR UPDATE
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Article"));
		if (version != null && !version.equals(a.get("version"))) {
			throw ApiException.conflict("stale", "Someone else changed this article a moment ago. Reload to see their change.");
		}
		return a;
	}

	/** Archived categories can stay on an article but not be chosen anew. */
	private void checkCategory(CurrentMember member, UUID categoryId, UUID current) {
		if (categoryId == null || categoryId.equals(current)) {
			return;
		}
		boolean ok = jdbc.sql("""
				SELECT count(*) > 0 FROM ticket_category WHERE id = :id AND organization_id = :org AND archived_at IS NULL
				""").param("id", categoryId).param("org", member.organizationId()).query(Boolean.class).single();
		if (!ok) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_category", "categoryId",
					"Choose a category from the list.");
		}
	}
}
