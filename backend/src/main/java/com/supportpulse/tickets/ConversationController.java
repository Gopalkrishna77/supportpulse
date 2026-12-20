package com.supportpulse.tickets;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.supportpulse.identity.CurrentMember;

/** Replies, internal notes, attachments and merging, for support staff. */
@RestController
class ConversationController {

	record MergeRequest(@NotNull Integer version, @NotNull(message = "Choose the ticket to merge into.") UUID targetId) {
	}

	/** The ticket after the reply, and how many messages others added while this one was being written. */
	record ReplyResult(TicketController.TicketView ticket, long othersReplied) {
	}

	private final ConversationService conversation;
	private final TicketController tickets;

	ConversationController(ConversationService conversation, TicketController tickets) {
		this.conversation = conversation;
		this.tickets = tickets;
	}

	@PostMapping(path = "/api/v1/tickets/{id}/messages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	ReplyResult reply(CurrentMember member, @PathVariable UUID id, @RequestParam String visibility,
			@RequestParam(required = false) String body, @RequestParam(required = false) String afterStatus,
			@RequestParam(required = false) Long lastSeenSeq,
			@RequestParam(name = "files", required = false) List<MultipartFile> files) {
		List<ConversationService.Upload> uploads = files == null ? List.of()
				: files.stream().filter(f -> !f.isEmpty() || f.getOriginalFilename() != null && !f.getOriginalFilename().isEmpty())
					.map(ConversationService::upload)
					.toList();
		long others = conversation.reply(member, id, visibility, body, afterStatus == null || afterStatus.isBlank() ? null : afterStatus,
				uploads, lastSeenSeq, Instant.now());
		return new ReplyResult(tickets.get(member, id), others);
	}

	@PostMapping("/api/v1/tickets/{id}/merge")
	TicketController.TicketView merge(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody MergeRequest body) {
		conversation.merge(member, id, body.targetId(), body.version(), Instant.now());
		return tickets.get(member, id);
	}

	/** Downloads a file. Always as a download, never shown inline, and never sniffed by the browser. */
	@GetMapping("/api/v1/tickets/{id}/attachments/{attachmentId}")
	ResponseEntity<byte[]> attachment(CurrentMember member, @PathVariable UUID id, @PathVariable UUID attachmentId) {
		member.requireStaff();
		ConversationService.Download file = conversation.attachment(member.organizationId(), id, attachmentId, false);
		return ResponseEntity.ok()
			.header(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(file.fileName(), java.nio.charset.StandardCharsets.UTF_8).build().toString())
			.header("X-Content-Type-Options", "nosniff")
			.header(HttpHeaders.CACHE_CONTROL, "private, no-store")
			.contentType(MediaType.parseMediaType(file.contentType()))
			.body(file.content());
	}
}
