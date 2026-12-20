package com.supportpulse.customers;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.customers.CustomerController.CompanyRequest;
import com.supportpulse.customers.CustomerController.CompanyRow;
import com.supportpulse.customers.CustomerController.CompanyView;
import com.supportpulse.customers.CustomerController.ContactRequest;
import com.supportpulse.customers.CustomerController.ContactRow;
import com.supportpulse.customers.CustomerController.ContactView;
import com.supportpulse.customers.CustomerController.Portal;
import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.PortalAccess;
import com.supportpulse.identity.Permission;
import com.supportpulse.shared.ApiException;
import com.supportpulse.shared.PageResponse;
import com.supportpulse.shared.Text;

/**
 * Client companies and contacts. Agents add and edit them while answering tickets; archiving needs
 * the support setup permission. Contacts whose email domain belongs to a company join it.
 */
@Service
public class CustomerService {

	/** Ticket statuses that still need work. */
	static final String OPEN_STATUSES = "('NEW', 'OPEN', 'PENDING', 'ESCALATED')";

	private final JdbcClient jdbc;
	private final AuditLog audit;
	private final PortalAccess portal;

	CustomerService(JdbcClient jdbc, AuditLog audit, PortalAccess portal) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.portal = portal;
	}

	// ---- Companies ----

	@Transactional(readOnly = true)
	PageResponse<CompanyRow> companies(CurrentMember member, String q, boolean archived, int page, int size) {
		member.requireStaff();
		int limit = Math.clamp(size, 1, 100);
		String where = """
				FROM customer_company c WHERE c.organization_id = :org AND (c.archived_at IS NOT NULL) = :archived
				  AND (:pattern = '%%' OR lower(c.name) LIKE :pattern ESCAPE '\\' OR c.email_domain LIKE :pattern ESCAPE '\\')
				""";
		long total = jdbc.sql("SELECT count(*) " + where)
			.param("org", member.organizationId())
			.param("archived", archived)
			.param("pattern", Text.likePattern(q))
			.query(Long.class)
			.single();
		List<CompanyRow> items = jdbc.sql("""
				SELECT c.id, c.name, c.email_domain, c.country_code, c.archived_at IS NOT NULL AS archived,
				       (SELECT count(*) FROM contact k WHERE k.company_id = c.id AND k.archived_at IS NULL) AS contacts,
				       (SELECT count(*) FROM ticket t WHERE t.company_id = c.id AND t.status IN """ + OPEN_STATUSES + """
				       ) AS open_tickets
				""" + where + " ORDER BY lower(c.name) LIMIT :limit OFFSET :offset")
			.param("org", member.organizationId())
			.param("archived", archived)
			.param("pattern", Text.likePattern(q))
			.param("limit", limit)
			.param("offset", Math.max(page, 0) * limit)
			.query((rs, n) -> new CompanyRow(rs.getObject("id", UUID.class), rs.getString("name"),
					rs.getString("email_domain"), rs.getString("country_code"), rs.getLong("contacts"),
					rs.getLong("open_tickets"), rs.getBoolean("archived")))
			.list();
		return new PageResponse<>(items, Math.max(page, 0), limit, total, (int) ((total + limit - 1) / limit));
	}

	@Transactional(readOnly = true)
	CompanyView company(CurrentMember member, UUID id) {
		member.requireStaff();
		Map<String, Object> c = row("customer_company", member, id, "Company");
		List<ContactRow> contacts = contactRows(member, "", id, false, 0, 100);
		return new CompanyView(id, (String) c.get("name"), (String) c.get("email_domain"), (String) c.get("country_code"),
				(String) c.get("notes"), c.get("archived_at") != null, ((Timestamp) c.get("created_at")).toInstant(),
				contacts, member.can(Permission.WORK_TICKETS), member.can(Permission.MANAGE_SUPPORT_SETUP));
	}

	@Transactional
	UUID createCompany(CurrentMember member, CompanyRequest body) {
		member.require(Permission.WORK_TICKETS);
		UUID id = UUID.randomUUID();
		Instant now = Instant.now();
		try {
			jdbc.sql("""
					INSERT INTO customer_company (id, organization_id, name, email_domain, country_code, notes, created_at, updated_at)
					VALUES (:id, :org, :name, :domain, :country, :notes, :now, :now)
					""")
				.param("id", id)
				.param("org", member.organizationId())
				.param("name", body.name().strip())
				.param("domain", domain(body.emailDomain()))
				.param("country", Text.clean(body.countryCode()))
				.param("notes", Text.clean(body.notes()))
				.param("now", Timestamp.from(now))
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw companyClash(ex);
		}
		audit.record(member.organizationId(), member.userId(), "company.created", "company", id,
				Map.of("name", body.name().strip()));
		return id;
	}

	@Transactional
	void updateCompany(CurrentMember member, UUID id, CompanyRequest body) {
		member.require(Permission.WORK_TICKETS);
		Map<String, Object> before = row("customer_company", member, id, "Company");
		try {
			jdbc.sql("""
					UPDATE customer_company SET name = :name, email_domain = :domain, country_code = :country, notes = :notes,
					       updated_at = now()
					WHERE id = :id
					""")
				.param("name", body.name().strip())
				.param("domain", domain(body.emailDomain()))
				.param("country", Text.clean(body.countryCode()))
				.param("notes", Text.clean(body.notes()))
				.param("id", id)
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw companyClash(ex);
		}
		List<String> fields = new ArrayList<>();
		if (!Objects.equals(before.get("name"), body.name().strip())) fields.add("name");
		if (!Objects.equals(before.get("email_domain"), domain(body.emailDomain()))) fields.add("emailDomain");
		if (!Objects.equals(before.get("country_code"), Text.clean(body.countryCode()))) fields.add("countryCode");
		if (!Objects.equals(before.get("notes"), Text.clean(body.notes()))) fields.add("notes");
		if (!fields.isEmpty()) {
			audit.record(member.organizationId(), member.userId(), "company.updated", "company", id,
					Map.of("name", body.name().strip(), "fields", fields));
		}
	}

	// ---- Contacts ----

	@Transactional(readOnly = true)
	PageResponse<ContactRow> contacts(CurrentMember member, String q, UUID company, boolean archived, int page, int size) {
		member.requireStaff();
		int limit = Math.clamp(size, 1, 100);
		long total = jdbc.sql("SELECT count(*) " + CONTACT_WHERE)
			.param("org", member.organizationId())
			.param("company", company)
			.param("archived", archived)
			.param("pattern", Text.likePattern(q))
			.query(Long.class)
			.single();
		return new PageResponse<>(contactRows(member, q, company, archived, page, limit), Math.max(page, 0), limit, total,
				(int) ((total + limit - 1) / limit));
	}

	private static final String CONTACT_WHERE = """
			FROM contact k LEFT JOIN customer_company c ON c.id = k.company_id
			WHERE k.organization_id = :org AND (k.archived_at IS NOT NULL) = :archived
			  AND (CAST(:company AS uuid) IS NULL OR k.company_id = :company)
			  AND (:pattern = '%%' OR lower(k.full_name) LIKE :pattern ESCAPE '\\' OR k.email LIKE :pattern ESCAPE '\\'
			       OR lower(c.name) LIKE :pattern ESCAPE '\\')
			""";

	private List<ContactRow> contactRows(CurrentMember member, String q, UUID company, boolean archived, int page,
			int limit) {
		return jdbc.sql("""
				SELECT k.id, k.full_name, k.email, k.company_id, c.name AS company, k.archived_at IS NOT NULL AS archived,
				       (SELECT count(*) FROM ticket t WHERE t.requester_id = k.id AND t.status IN """ + OPEN_STATUSES + """
				       ) AS open_tickets
				""" + CONTACT_WHERE + " ORDER BY lower(k.full_name), k.email LIMIT :limit OFFSET :offset")
			.param("org", member.organizationId())
			.param("company", company)
			.param("archived", archived)
			.param("pattern", Text.likePattern(q))
			.param("limit", limit)
			.param("offset", Math.max(page, 0) * limit)
			.query((rs, n) -> new ContactRow(rs.getObject("id", UUID.class), rs.getString("full_name"),
					rs.getString("email"), rs.getObject("company_id", UUID.class), rs.getString("company"),
					rs.getLong("open_tickets"), rs.getBoolean("archived")))
			.list();
	}

	@Transactional(readOnly = true)
	ContactView contact(CurrentMember member, UUID id) {
		member.requireStaff();
		Map<String, Object> k = jdbc.sql("""
				SELECT k.*, c.name AS company_name FROM contact k LEFT JOIN customer_company c ON c.id = k.company_id
				WHERE k.id = :id AND k.organization_id = :org
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Contact"));
		PortalAccess.Status status = portal.status(member.organizationId(), (UUID) k.get("user_id"), (String) k.get("email"));
		boolean archived = k.get("archived_at") != null;
		return new ContactView(id, (String) k.get("full_name"), (String) k.get("email"), (String) k.get("phone"),
				(String) k.get("job_title"), (UUID) k.get("company_id"), (String) k.get("company_name"),
				(String) k.get("notes"), archived, ((Timestamp) k.get("created_at")).toInstant(),
				member.can(Permission.WORK_TICKETS), member.can(Permission.MANAGE_SUPPORT_SETUP),
				new Portal(status.active(), status.invitedAt(),
						!archived && !status.active() && member.can(Permission.WORK_TICKETS),
						(status.active() || status.invitedAt() != null) && member.can(Permission.MANAGE_SUPPORT_SETUP)));
	}

	@Transactional
	UUID createContact(CurrentMember member, ContactRequest body) {
		member.require(Permission.WORK_TICKETS);
		return insertContact(member, body.fullName(), body.email(), body.phone(), body.jobTitle(), body.companyId(),
				body.notes());
	}

	/**
	 * Adds a contact while creating a ticket, or returns the existing one with that email address.
	 * Used by the tickets module; the caller has already checked permissions.
	 */
	@Transactional
	public UUID findOrCreateContact(CurrentMember member, String fullName, String email) {
		String clean = email.strip().toLowerCase(Locale.ROOT);
		UUID existing = jdbc.sql("SELECT id FROM contact WHERE organization_id = :org AND email = :email")
			.param("org", member.organizationId())
			.param("email", clean)
			.query(UUID.class)
			.optional()
			.orElse(null);
		return existing != null ? existing : insertContact(member, fullName, clean, null, null, null, null);
	}

	/**
	 * The contact with this address, or a new one for someone who wrote in for the first time.
	 * New contacts get no portal account until someone invites them.
	 */
	@Transactional
	public UUID findOrCreateContactFromEmail(UUID organizationId, String fullName, String email) {
		String clean = email.strip().toLowerCase(Locale.ROOT);
		UUID existing = jdbc.sql("SELECT id FROM contact WHERE organization_id = :org AND email = :email")
			.param("org", organizationId)
			.param("email", clean)
			.query(UUID.class)
			.optional()
			.orElse(null);
		if (existing != null) {
			return existing;
		}
		String name = fullName == null || fullName.isBlank() ? clean.substring(0, clean.indexOf('@')) : fullName.strip();
		return insertContact(organizationId, null, name.length() > 100 ? name.substring(0, 100) : name, clean, null, null,
				companyForDomain(organizationId, clean), null);
	}

	private UUID insertContact(CurrentMember member, String fullName, String email, String phone, String jobTitle,
			UUID companyId, String notes) {
		String clean = email.strip().toLowerCase(Locale.ROOT);
		UUID company = companyId != null ? checkCompany(member, companyId) : companyForDomain(member.organizationId(), clean);
		return insertContact(member.organizationId(), member.userId(), fullName, email, phone, jobTitle, company, notes);
	}

	private UUID insertContact(UUID organizationId, UUID actorId, String fullName, String email, String phone,
			String jobTitle, UUID company, String notes) {
		String clean = email.strip().toLowerCase(Locale.ROOT);
		UUID id = UUID.randomUUID();
		Instant now = Instant.now();
		try {
			jdbc.sql("""
					INSERT INTO contact (id, organization_id, company_id, full_name, email, phone, job_title, notes,
					                     created_at, updated_at)
					VALUES (:id, :org, :company, :name, :email, :phone, :title, :notes, :now, :now)
					""")
				.param("id", id)
				.param("org", organizationId)
				.param("company", company)
				.param("name", fullName.strip())
				.param("email", clean)
				.param("phone", Text.clean(phone))
				.param("title", Text.clean(jobTitle))
				.param("notes", Text.clean(notes))
				.param("now", Timestamp.from(now))
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw ApiException.field(HttpStatus.CONFLICT, "contact_exists", "email",
					"There is already a contact with this email address.");
		}
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("name", fullName.strip());
		details.put("email", clean);
		audit.record(organizationId, actorId, "contact.created", "contact", id, details);
		return id;
	}

	@Transactional
	void updateContact(CurrentMember member, UUID id, ContactRequest body) {
		member.require(Permission.WORK_TICKETS);
		Map<String, Object> before = row("contact", member, id, "Contact");
		String email = body.email().strip().toLowerCase(Locale.ROOT);
		if (!email.equals(before.get("email"))) {
			PortalAccess.Status status = portal.status(member.organizationId(), (UUID) before.get("user_id"),
					(String) before.get("email"));
			if (before.get("user_id") == null && (status.active() || status.invitedAt() != null)) {
				throw ApiException.field(HttpStatus.CONFLICT, "portal_email", "email",
						"This person has been invited to the portal with this address. Remove their portal access before changing it.");
			}
		}
		UUID company = body.companyId() == null ? null : checkCompany(member, body.companyId());
		try {
			jdbc.sql("""
					UPDATE contact SET full_name = :name, email = :email, phone = :phone, job_title = :title,
					       company_id = :company, notes = :notes, updated_at = now()
					WHERE id = :id
					""")
				.param("name", body.fullName().strip())
				.param("email", email)
				.param("phone", Text.clean(body.phone()))
				.param("title", Text.clean(body.jobTitle()))
				.param("company", company)
				.param("notes", Text.clean(body.notes()))
				.param("id", id)
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw ApiException.field(HttpStatus.CONFLICT, "contact_exists", "email",
					"There is already a contact with this email address.");
		}
		List<String> fields = new ArrayList<>();
		if (!Objects.equals(before.get("full_name"), body.fullName().strip())) fields.add("name");
		if (!Objects.equals(before.get("email"), email)) fields.add("email");
		if (!Objects.equals(before.get("company_id"), company)) fields.add("company");
		if (!Objects.equals(before.get("phone"), Text.clean(body.phone()))) fields.add("phone");
		if (!Objects.equals(before.get("job_title"), Text.clean(body.jobTitle()))) fields.add("jobTitle");
		if (!Objects.equals(before.get("notes"), Text.clean(body.notes()))) fields.add("notes");
		if (!fields.isEmpty()) {
			audit.record(member.organizationId(), member.userId(), "contact.updated", "contact", id,
					Map.of("name", body.fullName().strip(), "fields", fields));
		}
	}

	// ---- Portal access ----

	@Transactional
	void invitePortal(CurrentMember member, UUID id) {
		member.require(Permission.WORK_TICKETS);
		Map<String, Object> k = row("contact", member, id, "Contact");
		if (k.get("archived_at") != null) {
			throw ApiException.conflict("archived", "Restore this person before inviting them.");
		}
		portal.invite(member, (String) k.get("email"), (String) k.get("full_name"));
	}

	@Transactional
	void removePortal(CurrentMember member, UUID id) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		Map<String, Object> k = row("contact", member, id, "Contact");
		portal.remove(member, (UUID) k.get("user_id"), (String) k.get("email"), (String) k.get("full_name"));
	}

	// ---- Shared ----

	/** {@code table} is one of our own table names, never user input. */
	@Transactional
	void archive(CurrentMember member, String table, String kind, UUID id, boolean archive) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		Map<String, Object> row = row(table, member, id, kind.equals("company") ? "Company" : "Contact");
		if ((row.get("archived_at") != null) == archive) {
			return;
		}
		jdbc.sql("UPDATE " + table + " SET archived_at = " + (archive ? "now()" : "NULL") + ", updated_at = now() WHERE id = :id")
			.param("id", id)
			.update();
		Object name = row.containsKey("full_name") ? row.get("full_name") : row.get("name");
		audit.record(member.organizationId(), member.userId(), kind + (archive ? ".archived" : ".restored"), kind, id,
				Map.of("name", name));
	}

	private Map<String, Object> row(String table, CurrentMember member, UUID id, String what) {
		return jdbc.sql("SELECT * FROM " + table + " WHERE id = :id AND organization_id = :org")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound(what));
	}

	private UUID checkCompany(CurrentMember member, UUID companyId) {
		boolean ok = jdbc.sql("""
				SELECT count(*) > 0 FROM customer_company WHERE id = :id AND organization_id = :org AND archived_at IS NULL
				""").param("id", companyId).param("org", member.organizationId()).query(Boolean.class).single();
		if (!ok) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_company", "companyId",
					"Choose a company from the list.");
		}
		return companyId;
	}

	private UUID companyForDomain(UUID organizationId, String email) {
		String domain = email.substring(email.indexOf('@') + 1);
		return jdbc.sql("""
				SELECT id FROM customer_company WHERE organization_id = :org AND email_domain = :domain AND archived_at IS NULL
				""").param("org", organizationId).param("domain", domain).query(UUID.class).optional().orElse(null);
	}

	private static String domain(String value) {
		String clean = Text.clean(value);
		return clean == null ? null : clean.toLowerCase(Locale.ROOT);
	}

	private static ApiException companyClash(DuplicateKeyException ex) {
		boolean domain = String.valueOf(ex.getMessage()).contains("customer_company_domain_idx");
		return ApiException.field(HttpStatus.CONFLICT, domain ? "domain_taken" : "company_exists",
				domain ? "emailDomain" : "name",
				domain ? "Another company already uses this email domain." : "There is already a company with this name.");
	}
}
