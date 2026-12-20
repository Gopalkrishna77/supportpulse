package com.supportpulse.customers;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.supportpulse.identity.CurrentMember;
import com.supportpulse.shared.PageResponse;

/** Client companies and the people who ask for help. Support staff only. */
@RestController
class CustomerController {

	record CompanyRequest(@NotBlank(message = "Enter the company's name.") @Size(max = 120, message = "Use 120 characters or fewer.") String name,
			@Pattern(regexp = "|[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", message = "Enter a domain such as example.com, without @ or https://.") String emailDomain,
			@Pattern(regexp = "|[A-Z]{2}", message = "Choose a country from the list.") String countryCode,
			@Size(max = 2000, message = "Use 2,000 characters or fewer.") String notes) {
	}

	record ContactRequest(@NotBlank(message = "Enter the person's name.") @Size(max = 100, message = "Use 100 characters or fewer.") String fullName,
			@NotBlank(message = "Enter an email address.") @Email(message = "Enter a valid email address.") @Size(max = 254) String email,
			@Size(max = 40, message = "Use 40 characters or fewer.") String phone,
			@Size(max = 100, message = "Use 100 characters or fewer.") String jobTitle, UUID companyId,
			@Size(max = 2000, message = "Use 2,000 characters or fewer.") String notes) {
	}

	record CompanyRow(UUID id, String name, String emailDomain, String countryCode, long contacts, long openTickets,
			boolean archived) {
	}

	record ContactRow(UUID id, String fullName, String email, UUID companyId, String companyName, long openTickets,
			boolean archived) {
	}

	record CompanyView(UUID id, String name, String emailDomain, String countryCode, String notes, boolean archived,
			Instant createdAt, List<ContactRow> contacts, boolean canEdit, boolean canArchive) {
	}

	record ContactView(UUID id, String fullName, String email, String phone, String jobTitle, UUID companyId,
			String companyName, String notes, boolean archived, Instant createdAt, boolean canEdit, boolean canArchive,
			Portal portal) {
	}

	/** Whether the person can sign in to the customer portal, and what the viewer may change about it. */
	record Portal(boolean active, Instant invitedAt, boolean canInvite, boolean canRemove) {
	}

	private final CustomerService customers;

	CustomerController(CustomerService customers) {
		this.customers = customers;
	}

	@GetMapping("/api/v1/companies")
	PageResponse<CompanyRow> companies(CurrentMember member, @RequestParam(defaultValue = "") String q,
			@RequestParam(defaultValue = "false") boolean archived, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "25") int size) {
		return customers.companies(member, q, archived, page, size);
	}

	@PostMapping("/api/v1/companies")
	@ResponseStatus(HttpStatus.CREATED)
	CompanyView createCompany(CurrentMember member, @Valid @RequestBody CompanyRequest body) {
		return customers.company(member, customers.createCompany(member, body));
	}

	@GetMapping("/api/v1/companies/{id}")
	CompanyView company(CurrentMember member, @PathVariable UUID id) {
		return customers.company(member, id);
	}

	@PutMapping("/api/v1/companies/{id}")
	CompanyView updateCompany(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody CompanyRequest body) {
		customers.updateCompany(member, id, body);
		return customers.company(member, id);
	}

	@PostMapping("/api/v1/companies/{id}/archive")
	CompanyView archiveCompany(CurrentMember member, @PathVariable UUID id) {
		customers.archive(member, "customer_company", "company", id, true);
		return customers.company(member, id);
	}

	@PostMapping("/api/v1/companies/{id}/restore")
	CompanyView restoreCompany(CurrentMember member, @PathVariable UUID id) {
		customers.archive(member, "customer_company", "company", id, false);
		return customers.company(member, id);
	}

	@GetMapping("/api/v1/contacts")
	PageResponse<ContactRow> contacts(CurrentMember member, @RequestParam(defaultValue = "") String q,
			@RequestParam(required = false) UUID company, @RequestParam(defaultValue = "false") boolean archived,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
		return customers.contacts(member, q, company, archived, page, size);
	}

	@PostMapping("/api/v1/contacts")
	@ResponseStatus(HttpStatus.CREATED)
	ContactView createContact(CurrentMember member, @Valid @RequestBody ContactRequest body) {
		return customers.contact(member, customers.createContact(member, body));
	}

	@GetMapping("/api/v1/contacts/{id}")
	ContactView contact(CurrentMember member, @PathVariable UUID id) {
		return customers.contact(member, id);
	}

	@PutMapping("/api/v1/contacts/{id}")
	ContactView updateContact(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody ContactRequest body) {
		customers.updateContact(member, id, body);
		return customers.contact(member, id);
	}

	@PostMapping("/api/v1/contacts/{id}/portal-invitation")
	ContactView invite(CurrentMember member, @PathVariable UUID id) {
		customers.invitePortal(member, id);
		return customers.contact(member, id);
	}

	@PostMapping("/api/v1/contacts/{id}/portal-removal")
	ContactView removePortal(CurrentMember member, @PathVariable UUID id) {
		customers.removePortal(member, id);
		return customers.contact(member, id);
	}

	@PostMapping("/api/v1/contacts/{id}/archive")
	ContactView archiveContact(CurrentMember member, @PathVariable UUID id) {
		customers.archive(member, "contact", "contact", id, true);
		return customers.contact(member, id);
	}

	@PostMapping("/api/v1/contacts/{id}/restore")
	ContactView restoreContact(CurrentMember member, @PathVariable UUID id) {
		customers.archive(member, "contact", "contact", id, false);
		return customers.contact(member, id);
	}
}
