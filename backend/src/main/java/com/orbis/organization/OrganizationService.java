package com.orbis.organization;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.Tokens;
import com.orbis.identity.*;
import com.orbis.mail.Mailer;
import com.orbis.identity.AuthDtos.UserView;
import com.orbis.organization.OrganizationDtos.*;
import com.orbis.tenancy.TenantContext;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrganizationService {
    private final OrganizationRepository orgs;
    private final AppUserRepository users;
    private final InvitationRepository invitations;
    private final com.orbis.identity.SessionService sessions;
    private final AuditService audit;
    private final Mailer mailer;

    public OrganizationService(OrganizationRepository orgs, AppUserRepository users, InvitationRepository invitations,
                               com.orbis.identity.SessionService sessions, AuditService audit, Mailer mailer) {
        this.orgs = orgs;
        this.users = users;
        this.invitations = invitations;
        this.sessions = sessions;
        this.audit = audit;
        this.mailer = mailer;
    }

    @PreAuthorize("hasAuthority('ORG_READ')")
    @Transactional(readOnly = true)
    public OrganizationView current() {
        return OrganizationView.of(orgs.findById(TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Organization")));
    }

    @PreAuthorize("hasAuthority('ORG_MANAGE')")
    @Transactional
    public OrganizationView update(UpdateOrganizationRequest r) {
        try { ZoneId.of(r.timeZone()); } catch (DateTimeException e) {
            throw BusinessException.rule("INVALID_TIME_ZONE", "Unknown time zone: " + r.timeZone());
        }
        UUID tid = TenantContext.requireTenantId();
        Organization o = orgs.findById(tid).orElseThrow(() -> BusinessException.notFound("Organization"));
        Map<String, Object> before = snapshot(o);
        o.updateProfile(r.legalName().trim(), r.country(), r.currency(), r.timeZone(), r.taxId(), r.address(), r.contactEmail(), r.contactPhone());
        if (r.segregationOfDuties() != null) o.setSegregationOfDuties(r.segregationOfDuties());
        if (r.allowNegativeStock() != null) o.setAllowNegativeStock(r.allowNegativeStock());
        if (r.priceTolerancePercent() != null) o.setPriceTolerancePercent(r.priceTolerancePercent());
        if (r.requireMfa() != null) o.setRequireMfa(r.requireMfa());
        if (r.budgetBlocking() != null) o.setBudgetBlocking(r.budgetBlocking());
        audit.record(tid, TenantContext.currentUserId(), "ORGANIZATION_SETTINGS_CHANGED", "Organization", tid, before, snapshot(o));
        return OrganizationView.of(o);
    }

    /** The account supplier payments are made from; changing it is audited because it decides where money leaves. */
    @PreAuthorize("hasAuthority('ORG_MANAGE')")
    @Transactional
    public OrganizationView setBankAccount(BankAccountRequest r) {
        UUID tid = TenantContext.requireTenantId();
        Organization o = orgs.findById(tid).orElseThrow(() -> BusinessException.notFound("Organization"));
        String iban = com.orbis.common.BankAccount.requireIban(r.iban());
        String bic = com.orbis.common.BankAccount.requireBic(r.bic());
        if (iban == null && bic != null) throw BusinessException.rule("IBAN_REQUIRED", "Enter the IBAN together with the BIC");
        Map<String, Object> before = new java.util.HashMap<>();
        before.put("iban", o.getIban());
        before.put("bic", o.getBic());
        o.setBankAccount(iban, bic);
        Map<String, Object> after = new java.util.HashMap<>();
        after.put("iban", iban);
        after.put("bic", bic);
        audit.record(tid, TenantContext.currentUserId(), "ORGANIZATION_BANK_ACCOUNT_CHANGED", "Organization", tid, before, after);
        return OrganizationView.of(o);
    }

    @PreAuthorize("hasAuthority('USER_INVITE')")
    @Transactional
    public InvitationView invite(InviteRequest r) {
        UUID tid = TenantContext.requireTenantId();
        assertAssignable(Set.of(r.role()));
        if (r.role() == Role.ORG_OWNER && !TenantContext.principal().roles().contains(Role.ORG_OWNER)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Only an owner can invite another owner");
        }
        if (users.existsByEmailIgnoreCase(r.email())) throw BusinessException.conflict("EMAIL_TAKEN", "An account with this email already exists");
        String raw = Tokens.random();
        Invitation inv = invitations.save(new Invitation(tid, r.email(), r.role(), Tokens.hash(raw), TenantContext.currentUserId(),
                Instant.now().plus(Duration.ofDays(7))));
        audit.record(tid, TenantContext.currentUserId(), "USER_INVITED", "Invitation", inv.getId(), null,
                Map.of("email", inv.getEmail(), "role", inv.getRole().name()));
        String orgName = orgs.findById(tid).map(Organization::getLegalName).orElse("your organization");
        String inviter = users.findById(TenantContext.currentUserId()).map(AppUser::getFullName).orElse("A colleague");
        mailer.send(inv.getEmail(), inviter + " invited you to " + orgName + " on ORBIS",
                inviter + " invited you to join " + orgName + " on ORBIS as " + inv.getRole().name().toLowerCase().replace('_', ' ') + ".\n\nAccept the invitation (valid for 7 days):\n\n"
                        + mailer.link("/accept-invitation?token=" + raw) + "\n");
        // With a mail server the token travels only by e-mail; without one the inviter must hand it over.
        return new InvitationView(inv.getId(), inv.getEmail(), inv.getRole(), inv.getExpiresAt(), mailer.enabled() ? null : raw);
    }

    @PreAuthorize("hasAuthority('USER_READ')")
    @Transactional(readOnly = true)
    public Page<UserView> listUsers(Pageable pageable) {
        return users.findByTenantId(TenantContext.requireTenantId(), pageable).map(UserView::of);
    }

    @PreAuthorize("hasAuthority('USER_READ')")
    @Transactional(readOnly = true)
    public UserView getUser(UUID id) {
        return UserView.of(tenantUser(id));
    }

    @PreAuthorize("hasAuthority('USER_ROLE_MANAGE')")
    @Transactional
    public UserView updateRoles(UUID id, Set<Role> newRoles) {
        assertAssignable(newRoles);
        UUID tid = TenantContext.requireTenantId();
        AppUser u = tenantUser(id);
        Set<Role> old = EnumSet.copyOf(u.getRoles());
        if (old.contains(Role.ORG_OWNER) && !newRoles.contains(Role.ORG_OWNER) && users.countActiveWithRole(tid, Role.ORG_OWNER) <= 1) {
            throw BusinessException.rule("LAST_OWNER", "An organization must keep at least one active owner");
        }
        u.setRoles(newRoles);
        audit.record(tid, TenantContext.currentUserId(), "ROLE_CHANGED", "AppUser", id,
                Map.of("roles", old.stream().map(Enum::name).sorted().toList()),
                Map.of("roles", newRoles.stream().map(Enum::name).sorted().toList()));
        return UserView.of(u);
    }

    @PreAuthorize("hasAuthority('USER_ROLE_MANAGE')")
    @Transactional
    public UserView updateStatus(UUID id, UserStatus status) {
        if (status == UserStatus.INVITED) throw BusinessException.rule("INVALID_STATUS", "Status cannot be set to INVITED");
        UUID tid = TenantContext.requireTenantId();
        AppUser u = tenantUser(id);
        if (u.getId().equals(TenantContext.currentUserId())) throw BusinessException.rule("SELF_STATUS_CHANGE", "You cannot change your own status");
        if (status == UserStatus.DISABLED && u.getRoles().contains(Role.ORG_OWNER) && users.countActiveWithRole(tid, Role.ORG_OWNER) <= 1) {
            throw BusinessException.rule("LAST_OWNER", "An organization must keep at least one active owner");
        }
        if (u.getErasedAt() != null) throw BusinessException.rule("USER_ERASED", "This person's data was erased; the account cannot be used again");
        UserStatus old = u.getStatus();
        u.setStatus(status);
        if (status == UserStatus.DISABLED) sessions.endAll(u.getId());
        audit.record(tid, TenantContext.currentUserId(), "USER_STATUS_CHANGED", "AppUser", id, Map.of("status", old.name()), Map.of("status", status.name()));
        return UserView.of(u);
    }

    /** Tenant-scoped lookup: another tenant's user id is indistinguishable from a missing one (404). */
    private AppUser tenantUser(UUID id) {
        return users.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("User"));
    }

    private static void assertAssignable(Set<Role> roles) {
        if (roles.contains(Role.PLATFORM_ADMIN)) throw BusinessException.rule("ROLE_NOT_ASSIGNABLE", "PLATFORM_ADMIN cannot be assigned within an organization");
    }

    private static Map<String, Object> snapshot(Organization o) {
        var m = new java.util.LinkedHashMap<String, Object>();
        m.put("legalName", o.getLegalName());
        m.put("country", o.getCountry());
        m.put("currency", o.getCurrency());
        m.put("timeZone", o.getTimeZone());
        m.put("taxId", o.getTaxId());
        m.put("address", o.getAddress());
        m.put("contactEmail", o.getContactEmail());
        m.put("contactPhone", o.getContactPhone());
        m.put("segregationOfDuties", o.isSegregationOfDuties());
        m.put("allowNegativeStock", o.isAllowNegativeStock());
        m.put("priceTolerancePercent", o.getPriceTolerancePercent());
        m.put("requireMfa", o.isRequireMfa());
        return m;
    }
}
