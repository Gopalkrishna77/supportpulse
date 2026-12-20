package com.supportpulse.mail;

/** Delivers one email. Implementations throw when delivery fails, so the outbox can retry. */
public interface EmailSender {

	/**
	 * One email. {@code messageId}, {@code inReplyTo} and {@code references} thread it in the
	 * customer's mail program; {@code autoSubmitted} marks automatic messages (RFC 3834).
	 */
	record OutgoingEmail(String to, String subject, String body, String messageId, String inReplyTo,
			String references, String replyTo, boolean autoSubmitted) {

		public OutgoingEmail(String to, String subject, String body) {
			this(to, subject, body, null, null, null, null, false);
		}
	}

	/** False when messages are only captured locally and never leave the machine. */
	boolean live();

	/** Returns the provider's ID for the message. */
	String send(OutgoingEmail email) throws Exception;
}
