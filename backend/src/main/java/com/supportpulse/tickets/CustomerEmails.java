package com.supportpulse.tickets;

/**
 * The emails customers receive about their tickets. Each takes only public text: there is no way
 * to pass an internal note in, which is what keeps notes out of every email.
 */
final class CustomerEmails {

	private CustomerEmails() {
	}

	static String reply(String customerName, String agentName, String organizationName, String number, String publicText,
			int attachments) {
		StringBuilder body = new StringBuilder();
		body.append("Hi ").append(firstName(customerName)).append(",\n\n");
		body.append(publicText).append("\n\n");
		if (attachments > 0) {
			body.append(attachments == 1 ? "1 file is" : attachments + " files are")
				.append(" attached to this reply. You can download ")
				.append(attachments == 1 ? "it" : "them")
				.append(" from your request in the customer portal.\n\n");
		}
		body.append(firstName(agentName)).append("\n").append(organizationName).append(" support\n\n");
		body.append("Reply to this email to answer. Your request number is ").append(number).append(".");
		return body.toString();
	}

	static String merged(String customerName, String organizationName, String duplicateNumber, String mainNumber) {
		return "Hi " + firstName(customerName) + ",\n\n" + "We've merged your request " + duplicateNumber + " into "
				+ mainNumber + ", which is about the same thing, so everything is in one place. We'll reply there.\n\n"
				+ organizationName + " support";
	}

	static String firstName(String fullName) {
		String name = fullName == null ? "" : fullName.strip();
		int space = name.indexOf(' ');
		return space > 0 ? name.substring(0, space) : name.isEmpty() ? "there" : name;
	}
}
