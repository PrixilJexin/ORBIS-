# ADR 0006: Simulated SAP adapter behind a port

Status: accepted

Decision: ErpExportPort interface with a SimulatedSapAdapter that maps ORBIS records to a documented SAP-like contract (A_PurchaseOrder, A_BusinessPartner, material stock) and only returns payloads; no real connection is claimed.

A real S/4HANA integration would use released OData V4 APIs / IDocs via SAP BTP Integration Suite with OAuth2; documented in docs/integrations.md later.
