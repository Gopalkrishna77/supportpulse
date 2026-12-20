package com.supportpulse.teams;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.supportpulse.identity.CurrentMember;

/** Support teams (Customer Care, Technical Support), their members, and the staff who can work tickets. */
@RestController
class SupportTeamController {

	record TeamRequest(@NotBlank(message = "Enter the team's name.") @Size(max = 80, message = "Use 80 characters or fewer.") String name,
			@Size(max = 500, message = "Use 500 characters or fewer.") String description) {
	}

	record MembersRequest(@NotNull @Size(max = 200) List<UUID> userIds) {
	}

	record Person(UUID userId, String fullName, String role, boolean away) {
	}

	record TeamView(UUID id, String name, String description, boolean archived, List<Person> members, long openTickets,
			boolean canEdit, String assignmentMode) {
	}

	record AssignmentRequest(@NotNull String mode) {
	}

	record AvailabilityRequest(boolean away) {
	}

	record Availability(UUID userId, boolean away, Instant awaySince) {
	}

	record StaffMember(UUID userId, String fullName, String email, String role, List<UUID> teamIds, boolean away,
			long openTickets) {
	}

	record Teams(List<TeamView> teams, boolean canCreate) {
	}

	private final SupportTeamService teams;

	SupportTeamController(SupportTeamService teams) {
		this.teams = teams;
	}

	@GetMapping("/api/v1/teams")
	Teams list(CurrentMember member) {
		return teams.list(member);
	}

	@PostMapping("/api/v1/teams")
	@ResponseStatus(HttpStatus.CREATED)
	TeamView create(CurrentMember member, @Valid @RequestBody TeamRequest body) {
		return teams.view(member, teams.create(member, body));
	}

	@GetMapping("/api/v1/teams/{id}")
	TeamView get(CurrentMember member, @PathVariable UUID id) {
		return teams.view(member, id);
	}

	@PutMapping("/api/v1/teams/{id}")
	TeamView update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody TeamRequest body) {
		teams.update(member, id, body);
		return teams.view(member, id);
	}

	@PutMapping("/api/v1/teams/{id}/members")
	TeamView members(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody MembersRequest body) {
		teams.setMembers(member, id, body.userIds());
		return teams.view(member, id);
	}

	@PostMapping("/api/v1/teams/{id}/archive")
	TeamView archive(CurrentMember member, @PathVariable UUID id) {
		teams.archive(member, id, true);
		return teams.view(member, id);
	}

	@PostMapping("/api/v1/teams/{id}/restore")
	TeamView restore(CurrentMember member, @PathVariable UUID id) {
		teams.archive(member, id, false);
		return teams.view(member, id);
	}

	/** How new unassigned tickets in the team are given out: MANUAL, ROUND_ROBIN or FEWEST_OPEN. */
	@PutMapping("/api/v1/teams/{id}/assignment")
	TeamView assignment(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody AssignmentRequest body) {
		teams.setAssignment(member, id, body.mode());
		return teams.view(member, id);
	}

	@GetMapping("/api/v1/me/availability")
	Availability myAvailability(CurrentMember member) {
		return teams.availability(member, member.userId());
	}

	/** Away: automatic assignment passes you by. Your tickets stay yours. */
	@PutMapping("/api/v1/me/availability")
	Availability setMyAvailability(CurrentMember member, @RequestBody AvailabilityRequest body) {
		teams.setAvailability(member, member.userId(), body.away());
		return teams.availability(member, member.userId());
	}

	/** Team leads and admins mark someone else away or back, for example when they are ill. */
	@PutMapping("/api/v1/staff/{userId}/availability")
	Availability setAvailability(CurrentMember member, @PathVariable UUID userId, @RequestBody AvailabilityRequest body) {
		teams.setAvailability(member, userId, body.away());
		return teams.availability(member, userId);
	}

	/** Everyone who can work tickets, with their teams: for assignment pickers and team editing. */
	@GetMapping("/api/v1/staff")
	List<StaffMember> staff(CurrentMember member) {
		return teams.staff(member);
	}
}
