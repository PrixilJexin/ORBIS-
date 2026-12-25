package com.orbis.organization;

import com.orbis.identity.AuthDtos.UserView;
import com.orbis.organization.OrganizationDtos.*;
import jakarta.validation.Valid;
import java.util.UUID;
import com.orbis.common.PageResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class OrganizationController {
    private final OrganizationService service;
    private final PlatformService platform;

    private final DataProtectionService protection;

    public OrganizationController(OrganizationService service, PlatformService platform, DataProtectionService protection) {
        this.protection = protection;
        this.service = service;
        this.platform = platform;
    }

    @GetMapping("/organization") OrganizationView current() { return service.current(); }

    @PutMapping("/organization") OrganizationView update(@Valid @RequestBody UpdateOrganizationRequest r) { return service.update(r); }

    @PutMapping("/organization/bank-account") OrganizationView bankAccount(@Valid @RequestBody BankAccountRequest r) { return service.setBankAccount(r); }

    @PostMapping("/organization/invitations") @ResponseStatus(HttpStatus.CREATED)
    InvitationView invite(@Valid @RequestBody InviteRequest r) { return service.invite(r); }

    @GetMapping("/users")
    PageResponse<UserView> users(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return PageResponse.of(service.listUsers(PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), Sort.by("fullName"))));
    }

    @GetMapping("/users/{id}") UserView user(@PathVariable UUID id) { return service.getUser(id); }

    @PutMapping("/users/{id}/roles") UserView roles(@PathVariable UUID id, @Valid @RequestBody UpdateRolesRequest r) { return service.updateRoles(id, r.roles()); }

    @PutMapping("/users/{id}/status") UserView status(@PathVariable UUID id, @Valid @RequestBody UpdateStatusRequest r) { return service.updateStatus(id, r.status()); }

    @GetMapping("/platform/organizations")
    PageResponse<OrganizationView> organizations(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return PageResponse.of(platform.list(PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), Sort.by("createdAt").descending())));
    }

    @PostMapping("/platform/organizations/{id}/suspend") OrganizationView suspend(@PathVariable UUID id) { return platform.setStatus(id, OrganizationStatus.SUSPENDED); }

    public record DeletionRequest(@jakarta.validation.constraints.NotBlank String password, @jakarta.validation.constraints.NotBlank String confirmName) {}

    /** Owner: delete the organization. Access ends now; data is purged after the grace period. */
    @PostMapping("/organization/deletion") @ResponseStatus(HttpStatus.ACCEPTED)
    java.util.Map<String, Object> delete(@Valid @RequestBody DeletionRequest r) { return java.util.Map.of("purgeAfter", protection.requestDeletion(r.password(), r.confirmName())); }

    /** Owner: remove a disabled person's name and e-mail for good. */
    @PostMapping("/users/{id}/erase") UserView erase(@PathVariable UUID id) { return protection.eraseUser(id); }

    @PostMapping("/platform/organizations/{id}/restore") OrganizationView restore(@PathVariable UUID id) { return protection.restore(id); }

    @PostMapping("/platform/organizations/{id}/activate") OrganizationView activate(@PathVariable UUID id) { return platform.setStatus(id, OrganizationStatus.ACTIVE); }
}
