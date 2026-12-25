# ORBIS: road to a shippable product

Status as of 2026-12-25. "Built" items are in the code with automated tests; "Planned" items are scheduled in the order below; "Needs the owner" items cannot be finished without access or a decision from the product owner.

## 1. Core procure-to-pay (built)
Suppliers, requisitions, approval workflows with escalation and segregation of duties, purchase orders (PDF), goods receipts, inventory, invoices with three-way matching and overrides, supplier credit notes, notifications (in-app and e-mail), analytics and CSV exports, audit log, integrations (API keys, signed webhooks, SAP preview), CSV import, attachments with malware scanning.

## 2. Accounts and security (built)
Registration, invitations, roles, password reset, e-mail verification, two-step sign-in with organization policy, signed-in devices with immediate remote sign-out, rate limiting, Idempotency-Key, security headers, tenant isolation enforced by architecture tests, organization data export.

## 3. Product scope still to build (in this order)
| # | Item | Design decision taken (conventional default) |
|---|---|---|
| 3.1 | **Data protection: delete an organization, erase a person** (built) | Owner deletes the organization with password and name confirmation. Access ends at once; the data is purged after a 30-day grace period (configurable), during which a platform admin can restore it. Erasing a former user replaces name and e-mail with a placeholder and keeps the records they touched, because procurement and audit records must remain intact. |
| 3.2 | **Invoices without a purchase order** (services, utilities, subscriptions) (built) | Lines carry a description, amount, tax rate and spend category; no three-way match; always go through invoice approval; duplicate supplier invoice numbers are still refused. |
| 3.3 | **Payment runs** (built) | Finance selects approved invoices (net of approved credit notes), creates a run, downloads a SEPA credit transfer file (pain.001.001.09) and a CSV for any bank, then confirms the run, which marks the invoices paid. Supplier IBAN/BIC are validated (ISO 13616 checksum). No direct bank connection. |
| 3.4 | **Budgets** per department and year (built) | Requisitions and orders show remaining budget; committed = approved orders not yet invoiced, spent = approved invoices. Over budget warns by default; the organization can switch to blocking. |
| 3.5 | **Multiple currencies** (built) | Each order and invoice keeps its own currency; the organization maintains exchange rates to its base currency; analytics and budgets convert at the rate of the document date. |

## 4. Verification still to do (planned)
- Re-run the real-data harness after each feature (UCI Online Retail II, City of Chicago vendors) and extend it to non-PO invoices, payment runs and budgets.
- Load test against the local stack (concurrent users, p95 latency).
- Restore test of a database backup on the local stack.

## 5. Needs the owner
| Item | Why |
|---|---|
| GitHub repository | CI pipeline exists but has never run. |
| AWS account (staging first) | Terraform is validated but has never been applied; restore drill on RDS. |
| SMTP provider and sending domain (SPF/DKIM) | E-mail is built and tested against a local SMTP server only. |
| Identity provider for SSO (Microsoft Entra ID, Google Workspace, Okta…) | SSO needs a real tenant to register the app against. |
| Languages besides English | Which markets first. |
| Terms of service, privacy policy, data processing agreement | Legal text; the product shows them once supplied. |
| Supplier portal, RFQ/tenders, contracts | Large modules; decide whether they are in the first release. |
