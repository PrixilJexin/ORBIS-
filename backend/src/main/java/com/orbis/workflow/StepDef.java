package com.orbis.workflow;

import com.orbis.identity.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

@Embeddable
public class StepDef {
    @Enumerated(EnumType.STRING) @Column(name = "role", nullable = false) private Role role;
    @Column(name = "deadline_hours", nullable = false) private int deadlineHours;

    protected StepDef() {}
    public StepDef(Role role, int deadlineHours) { this.role = role; this.deadlineHours = deadlineHours; }
    public Role getRole() { return role; }
    public int getDeadlineHours() { return deadlineHours; }
}
