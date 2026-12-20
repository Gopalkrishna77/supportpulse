package com.supportpulse.knowledge;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.supportpulse.identity.CurrentMember;
import com.supportpulse.knowledge.ArticleController.ArticleRequest;
import com.supportpulse.knowledge.ArticleController.ArticleView;

/** Writes the demo's articles through the normal rules, each at its own time. */
@Component
public class DemoKnowledge {

	private final ArticleController articles;

	DemoKnowledge(ArticleController articles) {
		this.articles = articles;
	}

	/** A draft by {@code author}; published by {@code publisher} a day later unless that is null. */
	public UUID article(CurrentMember author, CurrentMember publisher, Instant at, UUID category, String title, String body) {
		ArticleView a = articles.create(author, new ArticleRequest(title, body, category, null), at);
		if (publisher != null) {
			articles.publish(publisher, a.id(), a.version(), at.plusSeconds(86_400));
		}
		return a.id();
	}

	/** Edits the working copy, leaving the published version as it was. */
	public void edit(CurrentMember author, UUID id, Instant at, String extra) {
		ArticleView a = articles.get(author, id);
		articles.update(author, id, new ArticleRequest(a.title(), a.body() + "\n\n" + extra, a.categoryId(), a.version()), at);
	}
}
