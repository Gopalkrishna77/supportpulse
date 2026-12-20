package com.supportpulse.mail;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Chooses how email leaves the application. The default captures it locally (see the dev
 * mailbox). Setting app.mail.provider=brevo and an API key sends real email through Brevo's
 * HTTPS API, which works on hosts that block SMTP ports.
 */
@Configuration
class MailConfig {

	@Bean
	@ConditionalOnProperty(name = "app.mail.provider", havingValue = "brevo")
	EmailSender brevoSender(@Value("${app.mail.brevo-api-key}") String apiKey,
			@Value("${app.mail.from-email}") String fromEmail, @Value("${app.mail.from-name}") String fromName,
			@Value("${app.mail.brevo-url:https://api.brevo.com}") String baseUrl) {
		if (apiKey.isBlank() || fromEmail.isBlank()) {
			throw new IllegalStateException("app.mail.brevo-api-key and app.mail.from-email are needed for Brevo");
		}
		SimpleClientHttpRequestFactory timeouts = new SimpleClientHttpRequestFactory();
		timeouts.setConnectTimeout(Duration.ofSeconds(5));
		timeouts.setReadTimeout(Duration.ofSeconds(15));
		RestClient client = RestClient.builder()
			.baseUrl(baseUrl)
			.requestFactory(timeouts)
			.defaultHeader("api-key", apiKey)
			.build();
		return new EmailSender() {
			@Override
			public boolean live() {
				return true;
			}

			@Override
			public String send(OutgoingEmail email) {
				Map<String, Object> body = new LinkedHashMap<>();
				body.put("sender", Map.of("email", fromEmail, "name", fromName));
				body.put("to", List.of(Map.of("email", email.to())));
				body.put("subject", email.subject());
				body.put("textContent", email.body());
				if (email.replyTo() != null) {
					body.put("replyTo", Map.of("email", email.replyTo()));
				}
				Map<String, String> headers = new LinkedHashMap<>();
				if (email.messageId() != null) {
					headers.put("Message-Id", email.messageId());
				}
				if (email.inReplyTo() != null) {
					headers.put("In-Reply-To", email.inReplyTo());
				}
				if (email.references() != null) {
					headers.put("References", email.references());
				}
				if (email.autoSubmitted()) {
					headers.put("Auto-Submitted", "auto-replied");
				}
				if (!headers.isEmpty()) {
					body.put("headers", headers);
				}
				Map<?, ?> response = client.post()
					.uri("/v3/smtp/email")
					.contentType(MediaType.APPLICATION_JSON)
					.body(body)
					.retrieve()
					.body(Map.class);
				return response == null ? null : String.valueOf(response.get("messageId"));
			}
		};
	}

	@Bean
	@ConditionalOnMissingBean
	EmailSender capturingSender() {
		return new EmailSender() {
			@Override
			public boolean live() {
				return false;
			}

			@Override
			public String send(OutgoingEmail email) {
				throw new IllegalStateException("Captured email is never sent");
			}
		};
	}
}
