package com.supportpulse.tickets;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Works out what a file really is from its first bytes, so a program renamed "invoice.pdf" is
 * refused. Only common document, image and log types are accepted.
 */
final class AttachmentTypes {

	static final int MAX_FILE_BYTES = 5 * 1024 * 1024;
	static final int MAX_MESSAGE_BYTES = 20 * 1024 * 1024;
	static final int MAX_FILES = 10;

	private AttachmentTypes() {
	}

	/** The content type, or null when the file isn't one we accept. */
	static String detect(byte[] bytes, String fileName) {
		String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
		if (starts(bytes, 0x25, 0x50, 0x44, 0x46, 0x2D)) {
			return "application/pdf";
		}
		if (starts(bytes, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) {
			return "image/png";
		}
		if (starts(bytes, 0xFF, 0xD8, 0xFF)) {
			return "image/jpeg";
		}
		if (starts(bytes, 0x47, 0x49, 0x46, 0x38)) {
			return "image/gif";
		}
		if (starts(bytes, 0x52, 0x49, 0x46, 0x46) && bytes.length >= 12 && bytes[8] == 'W' && bytes[9] == 'E'
				&& bytes[10] == 'B' && bytes[11] == 'P') {
			return "image/webp";
		}
		// Word and Excel files are zip archives; other archives are refused.
		if (starts(bytes, 0x50, 0x4B, 0x03, 0x04)) {
			if (name.endsWith(".docx")) {
				return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
			}
			if (name.endsWith(".xlsx")) {
				return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
			}
			return null;
		}
		if (isText(bytes)) {
			return name.endsWith(".csv") ? "text/csv" : "text/plain";
		}
		return null;
	}

	/** Valid UTF-8 without control characters other than tabs and line breaks. */
	private static boolean isText(byte[] bytes) {
		try {
			String text = StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT)
				.decode(ByteBuffer.wrap(bytes))
				.toString();
			return text.chars().noneMatch(c -> c < 0x20 && c != '\t' && c != '\n' && c != '\r' && c != '\f');
		}
		catch (CharacterCodingException ex) {
			return false;
		}
	}

	private static boolean starts(byte[] bytes, int... prefix) {
		if (bytes.length < prefix.length) {
			return false;
		}
		for (int i = 0; i < prefix.length; i++) {
			if ((bytes[i] & 0xFF) != prefix[i]) {
				return false;
			}
		}
		return true;
	}

	/** A file name safe to show and to send in a download header. */
	static String cleanName(String fileName) {
		String base = fileName == null ? "" : fileName.replace('\\', '/');
		base = base.substring(base.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"]", "").strip();
		if (base.isEmpty()) {
			base = "file";
		}
		return base.length() <= 200 ? base : base.substring(base.length() - 200);
	}
}
