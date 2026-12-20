package com.supportpulse.inbound;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EmailTextTest {

	@Test
	void htmlBecomesPlainText() {
		String html = """
				<html><head><style>p{color:red}</style></head><body>
				<p>Hi &amp; hello,</p><p>Line one<br>Line two</p>
				<script>alert(1)</script><div>Price &lt; &#163;5 &#x2014; thanks</div></body></html>
				""";
		assertThat(EmailText.htmlToText(html)).isEqualTo("Hi & hello,\nLine one\nLine two\nPrice < £5 — thanks");
	}

	@Test
	void theQuotedConversationIsCutOff() {
		assertThat(EmailText.withoutQuote("""
				Still broken, sorry.

				On Mon, 21 Dec 2026 at 09:15, Cloudharbor Support <support@cloudharbor.example> wrote:
				> Please try again.
				> Thanks
				""")).isEqualTo("Still broken, sorry.");
		assertThat(EmailText.withoutQuote("""
				Thanks, that worked.

				On Mon, 21 Dec 2026 at 09:15, Cloudharbor Support
				<support@cloudharbor.example> wrote:
				> Please try again.
				""")).isEqualTo("Thanks, that worked.");
		assertThat(EmailText.withoutQuote("""
				Yes please.
				________________________________
				From: Cloudharbor Support
				Sent: Monday
				""")).isEqualTo("Yes please.");
		assertThat(EmailText.withoutQuote("See below\n\n> old text\n> more")).isEqualTo("See below");
		// Nothing but a quote: keep it all rather than lose the message.
		assertThat(EmailText.withoutQuote("> only a quote")).isEqualTo("> only a quote");
	}

	@Test
	void automaticRepliesAndBouncesAreRecognised() {
		assertThat(EmailText.automatic("auto-replied", "claire@example.test", "Hello")).isTrue();
		assertThat(EmailText.automatic("no", "claire@example.test", "Hello")).isFalse();
		assertThat(EmailText.automatic(null, "MAILER-DAEMON@mail.example", "Failure")).isTrue();
		assertThat(EmailText.automatic(null, "claire@example.test", "Out of office: back Monday")).isTrue();
		assertThat(EmailText.automatic(null, "claire@example.test", "Automatic reply: [CH-1001] Help")).isTrue();
		assertThat(EmailText.automatic(null, "claire@example.test", "Re: [CH-1001] Help")).isFalse();
	}

	@Test
	void subjectsLoseReplyPrefixes() {
		assertThat(EmailText.ticketSubject("RE: Fwd: re:  Double bookings")).isEqualTo("Double bookings");
		assertThat(EmailText.ticketSubject("  ")).isEqualTo("(no subject)");
		assertThat(EmailText.ticketSubject("Report: numbers")).isEqualTo("Report: numbers");
	}
}
