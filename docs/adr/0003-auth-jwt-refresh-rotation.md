# ADR 0003: Short-lived JWT + rotating HttpOnly refresh cookie

Status: accepted

Decision: 10 min access JWT kept in memory; opaque refresh token hashed in DB, rotated on use with reuse detection, delivered as HttpOnly Secure SameSite=Strict cookie.

Consequences: XSS cannot steal long-lived credentials; requires a silent refresh on page load.
