package com.supportpulse.knowledge;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Finds published articles, for customers and for agents answering them. Only ever reads
 * published versions, so a draft can't leak through any search.
 */
@Component
public class ArticleSearch {

	public record Hit(UUID id, String title, String summary, String category) {
	}

	public record Published(UUID id, String title, String body, String category, Instant publishedAt) {
	}

	static final int SUMMARY_CHARS = 160;
	/** Enough of a message to know what it is about. */
	static final int MAX_TEXT = 5_000;

	private static final String LIVE = """
			 FROM article a JOIN article_version v ON v.article_id = a.id AND v.number = a.published_number
			LEFT JOIN ticket_category c ON c.id = v.category_id
			WHERE a.organization_id = :org
			""";

	private final JdbcClient jdbc;

	ArticleSearch(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Published articles, best match first; all of them, by title, without a query. */
	public List<Hit> search(UUID organizationId, String query, int limit) {
		String q = query == null ? "" : query.strip();
		if (q.length() > 200) {
			q = q.substring(0, 200);
		}
		if (q.isEmpty()) {
			return hits("SELECT a.id, v.title, v.body, c.name" + LIVE + " ORDER BY lower(v.title) LIMIT :limit", organizationId,
					"", limit);
		}
		// The title is also matched as typed, so a half-typed word already finds something.
		return hits("SELECT a.id, v.title, v.body, c.name" + LIVE + """
				  AND ((v.title_search || v.body_search) @@ websearch_to_tsquery('english', :q)
				       OR position(lower(:q) IN lower(v.title)) > 0)
				ORDER BY ts_rank_cd(setweight(v.title_search, 'A') || v.body_search, websearch_to_tsquery('english', :q)) DESC,
				         lower(v.title)
				LIMIT :limit
				""", organizationId, q, limit);
	}

	/**
	 * Articles about what someone wrote. Each of its words found in an article's title counts 3,
	 * in the body 1, times how rare the word is among the articles: "payouts" says more than
	 * "days". An article needs at least two matching words, one of them in the title, so a
	 * single common word suggests nothing, and more than half the best one's score.
	 */
	public List<Hit> suggest(UUID organizationId, String text, int limit) {
		String t = text == null ? "" : text.strip();
		if (t.isEmpty()) {
			return List.of();
		}
		return hits("""
				WITH live AS (SELECT a.id, v.title, v.body, c.name, v.title_search, v.body_search
				""" + LIVE + """
				), asked AS (
				  SELECT DISTINCT quote_literal(lexeme)::tsquery AS word FROM unnest(to_tsvector('english', :q))
				), words AS (
				  SELECT word, ln(1 + (SELECT count(*) FROM live)::float / used) AS weight
				  FROM (SELECT word, (SELECT count(*) FROM live WHERE (title_search || body_search) @@ word) AS used FROM asked) u
				  WHERE used > 0
				), scored AS (
				  SELECT l.id, l.title, l.body, l.name, count(*) AS matched,
				         count(*) FILTER (WHERE l.title_search @@ word) AS in_title,
				         sum(weight * (CASE WHEN l.title_search @@ word THEN 3 ELSE 0 END
				                       + CASE WHEN l.body_search @@ word THEN 1 ELSE 0 END)) AS score
				  FROM live l JOIN words ON (l.title_search || l.body_search) @@ word
				  GROUP BY l.id, l.title, l.body, l.name
				)
				SELECT id, title, body, name FROM (
				  SELECT *, max(score) OVER () AS best FROM scored WHERE in_title >= 1 AND matched >= 2
				) close
				WHERE score * 2 > best
				ORDER BY score DESC, lower(title) LIMIT :limit
				""", organizationId, t.length() > MAX_TEXT ? t.substring(0, MAX_TEXT) : t, limit);
	}

	public Published published(UUID organizationId, UUID id) {
		return jdbc.sql("SELECT a.id, v.title, v.body, c.name, v.published_at" + LIVE + " AND a.id = :id")
			.param("org", organizationId)
			.param("id", id)
			.query((rs, n) -> new Published(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
					rs.getTimestamp(5).toInstant()))
			.optional()
			.orElse(null);
	}

	private List<Hit> hits(String sql, UUID organizationId, String q, int limit) {
		return jdbc.sql(sql)
			.param("org", organizationId)
			.param("q", q)
			.param("limit", limit)
			.query((rs, n) -> new Hit(rs.getObject(1, UUID.class), rs.getString(2), summary(rs.getString(3)), rs.getString(4)))
			.list();
	}

	/** The article's first sentences, without headings, list marks or formatting. */
	static String summary(String body) {
		String text = body.replaceAll("(?m)^#{2,3}\\s.*$", "").replaceAll("(?m)^(?:[-*]|\\d+[.)])\\s+", "");
		String plain = plain(text).replaceAll("\\s+", " ").strip();
		if (plain.length() <= SUMMARY_CHARS) {
			return plain;
		}
		int cut = plain.lastIndexOf(' ', SUMMARY_CHARS);
		return plain.substring(0, cut > 0 ? cut : SUMMARY_CHARS) + "…";
	}

	/** "## Heading", "**bold**" and "[text](link)" as they would be read out: for emails and summaries. */
	static String plain(String body) {
		return body.replaceAll("(?m)^#{2,3}\\s+", "")
			.replaceAll("\\*\\*(.+?)\\*\\*", "$1")
			.replaceAll("\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)", "$1 ($2)");
	}
}
