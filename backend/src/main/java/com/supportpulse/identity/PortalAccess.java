package com.supportpulse.identity;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.mail.MailOutbox;
import com.supportpulse.shared.ApiException;
import com.supportpulse.shared.SecureTokens;

/**
 * Customer portal accounts. A customer is a member with the CUSTOMER role, invited from their
 * contact page through the same invitation links staff use. The caller checks permissions.
 */
@Component
public class PortalAccess {

	/** {@code active}: can sign in now. {@code invitedAt}: an invitation is waiting to be accepted. */
	public record Status(boolean active, Instant invitedAt) {
	}

	private final AppUserRepository users;
	private final MembershipRepository memberships;
	private final InvitationRepository invitations;
	private final MailOutbox mail;
	private final AuditLog audit;
	private final String webOrigin;

	PortalAccess(AppUserRepository users, MembershipRepository memberships, InvitationRepository invitations,
			MailOutbox mail, AuditLog audit, @Value("${app.web-origin}") String webOrigin) {
		this.users = users;
		this.memberships = memberships;
		this.invitations = invitations;
		this.mail = mail;
		this.audit = audit;
		this.webOrigin = webOrigin;
	}

	/** The portal account of the person with this user id (if linked) or email address. */
	@Transactional(readOnly = true)
	public Status status(UUID organizationId, UUID userId, String email) {
		Optional<Membership> membership = membership(organizationId, userId, email);
		boolean active = membership.filter(m -> m.getRole() == Role.CUSTOMER && m.isActive()).isPresent();
		Instant invited = invitations.findOpen(organizationId, email)
			.filter(i -> i.getRole() == Role.CUSTOMER && !i.isExpired())
			.map(Invitation::getCreatedAt)
			.orElse(null);
		return new Status(active, invited);
	}

	/** Emails the contact a link to set a password for the portal. Inviting again replaces the link. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void invite(CurrentMember member, String email, String contactName) {
		String address = AccountService.normalizeEmail(email);
		Optional<Membership> existing = users.findByEmail(address)
			.flatMap(u -> memberships.findByOrganizationIdAndUserId(member.organizationId(), u.getId()));
		if (existing.filter(m -> m.getRole().staff()).isPresent()) {
			throw ApiException.conflict("staff_address", "This address belongs to someone on your team.");
		}
		if (existing.filter(m -> m.getRole() == Role.CUSTOMER && m.isActive()).isPresent()) {
			throw ApiException.conflict("already_active", contactName + " can already sign in to the portal.");
		}
		invitations.findOpen(member.organizationId(), address).ifPresent(previous -> {
			previous.revoke();
			invitations.saveAndFlush(previous);
		});
		String token = SecureTokens.newToken();
		Invitation invitation = invitations.save(new Invitation(member.organizationId(), address, Role.CUSTOMER,
				SecureTokens.hash(token), member.userId()));
		mail.capture(member.organizationId(), "portal_invitation", address,
				"Your %s support portal account".formatted(member.organizationName()), """
						Hello %s,

						%s has set up a support portal account for you at %s. There you can raise requests, follow
						our replies and send files.

						Choose your password within 7 days:

						%s/invite#token=%s
						""".formatted(contactName, member.fullName(), member.organizationName(), webOrigin, token));
		audit.record(member.organizationId(), member.userId(), "portal.invited", "invitation", invitation.getId(),
				Map.of("email", address, "name", contactName));
	}

	/** Takes away portal access: the account can no longer sign in here, and open invitations stop working. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void remove(CurrentMember member, UUID userId, String email, String contactName) {
		membership(member.organizationId(), userId, email).filter(m -> m.getRole() == Role.CUSTOMER && m.isActive())
			.ifPresent(m -> m.changeStatus(MembershipStatus.DEACTIVATED));
		invitations.findOpen(member.organizationId(), AccountService.normalizeEmail(email))
			.filter(i -> i.getRole() == Role.CUSTOMER)
			.ifPresent(Invitation::revoke);
		audit.record(member.organizationId(), member.userId(), "portal.removed", "contact", null,
				Map.of("email", email, "name", contactName));
	}

	private Optional<Membership> membership(UUID organizationId, UUID userId, String email) {
		if (userId != null) {
			return memberships.findByOrganizationIdAndUserId(organizationId, userId);
		}
		return users.findByEmail(AccountService.normalizeEmail(email))
			.flatMap(u -> memberships.findByOrganizationIdAndUserId(organizationId, u.getId()));
	}
}
