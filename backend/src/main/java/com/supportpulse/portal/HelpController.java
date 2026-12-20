package com.supportpulse.portal;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.supportpulse.identity.CurrentMember;
import com.supportpulse.knowledge.ArticleSearch;
import com.supportpulse.knowledge.ArticleSearch.Hit;
import com.supportpulse.knowledge.ArticleSearch.Published;
import com.supportpulse.shared.ApiException;
import com.supportpulse.shared.RateLimiter;

/** The help centre: published articles for signed-in customers. */
@RestController
class HelpController {

	/** {@code helpful} is this customer's own answer, if they gave one. */
	record Article(UUID id, String title, String body, String category, Instant publishedAt, Boolean helpful) {
	}

	record SuggestRequest(String subject, String description) {
	}

	record FeedbackRequest(@NotNull Boolean helpful) {
	}

	private final RateLimiter suggestions = new RateLimiter(600, Duration.ofHours(1));

	private final PortalService portal;
	private final ArticleSearch articles;
	private final JdbcClient jdbc;

	HelpController(PortalService portal, ArticleSearch articles, JdbcClient jdbc) {
		this.portal = portal;
		this.articles = articles;
		this.jdbc = jdbc;
	}

	@GetMapping("/api/v1/portal/articles")
	List<Hit> search(CurrentMember member, @RequestParam(defaultValue = "") String q) {
		portal.me(member);
		return articles.search(member.organizationId(), q, 50);
	}

	@GetMapping("/api/v1/portal/articles/{id}")
	Article article(CurrentMember member, @PathVariable UUID id) {
		PortalService.Me me = portal.me(member);
		Published a = published(member, id);
		Boolean helpful = jdbc.sql("SELECT helpful FROM article_feedback WHERE article_id = :id AND contact_id = :me")
			.param("id", id)
			.param("me", me.contactId())
			.query(Boolean.class)
			.optional()
			.orElse(null);
		return new Article(a.id(), a.title(), a.body(), a.category(), a.publishedAt(), helpful);
	}

	/** Articles that may answer a request being written. A POST, so what customers type stays out of access logs. */
	@PostMapping("/api/v1/portal/articles/suggest")
	List<Hit> suggest(CurrentMember member, @RequestBody SuggestRequest body) {
		PortalService.Me me = portal.me(member);
		if (!suggestions.tryAcquire(me.contactId().toString())) {
			return List.of();
		}
		return articles.suggest(member.organizationId(),
				(body.subject() == null ? "" : body.subject()) + " " + (body.description() == null ? "" : body.description()),
				3);
	}

	/** "Did this help?" Answering again replaces the earlier answer. */
	@PutMapping("/api/v1/portal/articles/{id}/feedback")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void feedback(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody FeedbackRequest body) {
		PortalService.Me me = portal.me(member);
		published(member, id);
		jdbc.sql("""
				INSERT INTO article_feedback (organization_id, article_id, contact_id, helpful, updated_at)
				VALUES (:org, :id, :me, :helpful, now())
				ON CONFLICT (article_id, contact_id) DO UPDATE SET helpful = :helpful, updated_at = now()
				""")
			.param("org", member.organizationId())
			.param("id", id)
			.param("me", me.contactId())
			.param("helpful", body.helpful())
			.update();
	}

	private Published published(CurrentMember member, UUID id) {
		Published a = articles.published(member.organizationId(), id);
		if (a == null) {
			throw ApiException.notFound("Article");
		}
		return a;
	}
}
