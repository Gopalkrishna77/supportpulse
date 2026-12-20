package com.supportpulse.inbound;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns an incoming email into the text we keep: HTML becomes plain text (nothing a customer
 * writes is ever shown as HTML), the quoted earlier conversation is cut off, and automatic
 * replies and bounces are recognised. Pure functions, tested on their own.
 */
final class EmailText {

	private EmailText() {
	}

	private static final Pattern DROP = Pattern.compile("(?is)<(script|style|head)[^>]*>.*?</\\1>");
	private static final Pattern BREAKS = Pattern.compile("(?i)<br\\s*/?>|</(p|div|li|tr|h[1-6]|blockquote)>");
	private static final Pattern TAGS = Pattern.compile("(?s)<[^>]*>");
	private static final Pattern NUMERIC = Pattern.compile("&#(x?)([0-9a-fA-F]+);");

	/** Plain text from HTML: line breaks kept, tags removed, common entities decoded. */
	static String htmlToText(String html) {
		// Line breaks in HTML source mean nothing; only tags break lines.
		String text = DROP.matcher(html).replaceAll("").replaceAll("\\s+", " ");
		text = BREAKS.matcher(text).replaceAll("\n");
		text = TAGS.matcher(text).replaceAll("");
		text = text.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
			.replace("&#39;", "'").replace("&apos;", "'");
		Matcher m = NUMERIC.matcher(text);
		StringBuilder out = new StringBuilder();
		while (m.find()) {
			int code;
			try {
				code = Integer.parseInt(m.group(2), m.group(1).isEmpty() ? 10 : 16);
			}
			catch (NumberFormatException ex) {
				code = '?';
			}
			m.appendReplacement(out, Matcher.quoteReplacement(Character.isValidCodePoint(code) ? Character.toString(code) : "?"));
		}
		m.appendTail(out);
		// &amp; last, so "&amp;lt;" stays "&lt;".
		return tidy(String.join("\n", out.toString().replace("&amp;", "&").lines().map(String::strip).toList()));
	}

	private static final List<Pattern> QUOTE_STARTS = List.of(
			// Gmail and Apple Mail: "On Mon, 21 Dec 2026 at 09:15, Claire <claire@…> wrote:"
			Pattern.compile("(?im)^On\\s.{0,200}?wrote:\\s*$"),
			// The same, wrapped over two lines.
			Pattern.compile("(?im)^On\\s.{0,120}\\n.{0,120}wrote:\\s*$"),
			Pattern.compile("(?im)^-{2,}\\s*Original Message\\s*-{2,}\\s*$"),
			// Outlook: a rule, then "From:".
			Pattern.compile("(?im)^_{10,}\\s*$"),
			Pattern.compile("(?im)^From:\\s.+\\n(Sent|Date):\\s.+$"));

	private static final Pattern QUOTED_LINE = Pattern.compile("(?m)^>.*$");

	/** The new part of a reply: everything before the quoted earlier conversation. */
	static String withoutQuote(String text) {
		String body = text.replace("\r\n", "\n");
		int cut = body.length();
		for (Pattern p : QUOTE_STARTS) {
			Matcher m = p.matcher(body);
			if (m.find() && m.start() < cut) {
				cut = m.start();
			}
		}
		String kept = body.substring(0, cut);
		// Lines quoted with ">" at the end of what is left.
		String[] lines = kept.split("\n", -1);
		int end = lines.length;
		while (end > 0 && (lines[end - 1].isBlank() || QUOTED_LINE.matcher(lines[end - 1]).matches())) {
			end--;
		}
		String result = tidy(String.join("\n", java.util.Arrays.copyOf(lines, end)));
		// If cutting left nothing, the whole email was the message.
		return result.isEmpty() ? tidy(body) : result;
	}

	private static final List<String> AUTO_SUBJECTS = List.of("auto:", "automatic reply", "auto-reply", "autoreply",
			"auto reply", "out of office", "out of the office", "undeliverable", "undelivered mail",
			"delivery status notification", "mail delivery failed", "returned mail", "delivery failure");

	/**
	 * True for automatic replies and bounces: an Auto-Submitted header other than "no" (RFC 3834),
	 * a mail system's sender address, or a subject such as "Out of office".
	 */
	static boolean automatic(String autoSubmitted, String fromAddress, String subject) {
		if (autoSubmitted != null && !autoSubmitted.isBlank() && !autoSubmitted.strip().equalsIgnoreCase("no")) {
			return true;
		}
		String local = fromAddress.contains("@") ? fromAddress.substring(0, fromAddress.indexOf('@')) : fromAddress;
		local = local.toLowerCase(Locale.ROOT);
		if (local.equals("mailer-daemon") || local.equals("postmaster")) {
			return true;
		}
		String s = subject == null ? "" : subject.strip().toLowerCase(Locale.ROOT);
		return AUTO_SUBJECTS.stream().anyMatch(s::startsWith);
	}

	private static final Pattern REPLY_PREFIX = Pattern.compile("(?i)^((re|fw|fwd|aw|sv|tr)\\s*:\\s*)+");

	/** "Re: Fwd: Double bookings" becomes "Double bookings"; empty becomes "(no subject)". */
	static String ticketSubject(String subject) {
		String s = subject == null ? "" : REPLY_PREFIX.matcher(subject.strip()).replaceFirst("").strip();
		if (s.isEmpty()) {
			return "(no subject)";
		}
		return s.length() > 200 ? s.substring(0, 199) + "…" : s;
	}

	/** Trims each line's end, at most one blank line in a row, no blank start or end. */
	static String tidy(String text) {
		String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
		StringBuilder out = new StringBuilder();
		int blanks = 0;
		for (String line : lines) {
			String l = line.stripTrailing();
			if (l.isBlank()) {
				blanks++;
				continue;
			}
			if (!out.isEmpty()) {
				out.append(blanks > 0 ? "\n\n" : "\n");
			}
			out.append(l);
			blanks = 0;
		}
		return out.toString();
	}
}
