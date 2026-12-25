export type Role =
  | 'PLATFORM_ADMIN'
  | 'ORG_OWNER'
  | 'PROCUREMENT_MANAGER'
  | 'DEPARTMENT_MANAGER'
  | 'FINANCE_MANAGER'
  | 'WAREHOUSE_MANAGER'
  | 'EMPLOYEE'

export const ROLES: Role[] = ['ORG_OWNER', 'PROCUREMENT_MANAGER', 'DEPARTMENT_MANAGER', 'FINANCE_MANAGER', 'WAREHOUSE_MANAGER', 'EMPLOYEE']

export type Permission = string

export interface User {
  id: string
  tenantId: string
  email: string
  fullName: string
  status: string
  roles: Role[]
  permissions: Permission[]
  emailVerified: boolean
  emailNotifications: boolean
  mfaEnabled: boolean
  /** The organization requires two-step sign-in and this user has not set it up yet. */
  mfaSetupRequired: boolean
}

export interface Page<T> {
  items: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

export interface Supplier {
  id: string
  code: string
  legalName: string
  tradingName?: string | null
  contactPerson?: string | null
  email?: string | null
  phone?: string | null
  address?: string | null
  country?: string | null
  vatId?: string | null
  paymentTerms?: string | null
  bankAccountRef?: string | null
  iban?: string | null
  bic?: string | null
  category?: string | null
  status: 'ACTIVE' | 'INACTIVE' | 'BLOCKED' | 'ARCHIVED'
  notes?: string | null
  createdAt: string
}

export interface ReqLine {
  lineNo: number
  description: string
  sku?: string | null
  quantity: string
  unit?: string | null
  estimatedUnitCost: string
  lineTotal: string
}
export interface RequisitionSummary {
  id: string
  number: string
  requesterName: string
  department?: string | null
  priority: string
  status: string
  requiredDate?: string | null
  totalEstimate: string
  currency: string
  createdAt: string
}
export interface Requisition extends RequisitionSummary {
  requesterId: string
  justification?: string | null
  rejectionReason?: string | null
  lines: ReqLine[]
}

export interface PoLine {
  id: string
  lineNo: number
  description: string
  sku?: string | null
  quantity: string
  unitPrice: string
  taxRate: string
  lineSubtotal: string
  lineTax: string
  lineTotal: string
}
export interface PurchaseOrderSummary {
  id: string
  number: string
  supplierId: string
  supplierName: string
  status: string
  orderDate: string
  expectedDeliveryDate?: string | null
  grandTotal: string
  currency: string
}
export interface PurchaseOrder extends PurchaseOrderSummary {
  requisitionId?: string | null
  department?: string | null
  deliveryAddress?: string | null
  paymentTerms?: string | null
  subtotal: string
  taxTotal: string
  sentAt?: string | null
  createdBy?: string
  lines: PoLine[]
}

export interface HistoryItem {
  from?: string | null
  to: string
  userName?: string | null
  comment?: string | null
  createdAt: string
}
export interface CommentItem {
  id: string
  userName: string
  text: string
  createdAt: string
}

export interface Product {
  id: string
  sku: string
  name: string
  description?: string | null
  category?: string | null
  unit: string
  barcode?: string | null
  reorderThreshold: string
  preferredSupplierId?: string | null
  unitCost: string
  status: 'ACTIVE' | 'DISCONTINUED'
}
export interface Warehouse {
  id: string
  code: string
  name: string
  address?: string | null
  managerId?: string | null
  managerName?: string | null
  status: string
}
export interface StockRow {
  warehouseId: string
  warehouseCode: string
  productId: string
  sku: string
  productName: string
  unit: string
  quantity: string
  reserved: string
  available: string
  unitCost: string
  value: string
  reorderThreshold: string
}
export interface Movement {
  id: string
  type: string
  warehouseCode: string
  sku: string
  quantityDelta: string
  quantityAfter: string
  referenceType?: string | null
  reason?: string | null
  userName?: string | null
  createdAt: string
}
export interface InventoryDashboard {
  totalSkus: number
  totalStockValue: string
  lowStock: { productId: string; sku: string; name: string; onHand: string; reorderThreshold: string }[]
  outOfStock: { productId: string; sku: string; name: string; onHand: string; reorderThreshold: string }[]
  recentMovements: Movement[]
  stockByWarehouse: { warehouseId: string; code: string; name: string; skus: number; quantity: string; value: string }[]
  trend: { day: string; inbound: string; outbound: string }[]
}

export interface ReceiptSummary {
  id: string
  number: string
  purchaseOrderId: string
  deliveryNote: string
  receiptDate: string
  createdAt: string
}
export interface Receipt {
  id: string
  number: string
  purchaseOrderId: string
  purchaseOrderNumber: string
  warehouseCode: string
  deliveryNote: string
  receiptDate: string
  notes?: string | null
  receivedByName?: string | null
  purchaseOrderStatus: string
  lines: { lineNo: number; sku?: string | null; description: string; receivedQuantity: string; damagedQuantity: string; rejectedQuantity: string; acceptedQuantity: string }[]
}
export interface ExpectedItems {
  purchaseOrderId: string
  number: string
  status: string
  receivable: boolean
  lines: { poLineId: string; lineNo: number; sku?: string | null; description: string; ordered: string; received: string; remaining: string }[]
}

export interface InvoiceSummary {
  id: string
  number: string
  supplierName: string
  /** null for an invoice without a purchase order */
  purchaseOrderNumber: string | null
  supplierInvoiceNumber: string
  invoiceDate: string
  dueDate: string
  currency: string
  grandTotal: string
  status: string
}
export interface InvoiceException {
  id: string
  code: string
  message: string
  status: 'OPEN' | 'OVERRIDDEN' | string
  resolvedByName?: string | null
  resolutionNote?: string | null
}
export interface InvoiceLine {
  id: string
  lineNo: number
  poLineId: string | null
  poLineNo: number | null
  sku?: string | null
  category?: string | null
  description: string
  quantity: string
  unitPrice: string
  taxRate: string
  lineSubtotal: string
  lineTax: string
  lineTotal: string
}
export interface Invoice extends InvoiceSummary {
  purchaseOrderId: string | null
  department?: string | null
  supplierId: string
  subtotal: string
  taxTotal: string
  declaredTotal: string
  notes?: string | null
  createdByName?: string | null
  createdBy?: string
  paymentReference?: string | null
  paidAt?: string | null
  creditedTotal: string
  netPayable: string
  openExceptions: number
  lines: InvoiceLine[]
  exceptions: InvoiceException[]
}
export interface MatchView {
  priceTolerancePercent: string
  computedTotal: string
  declaredTotal: string
  matched: boolean
  lines: {
    poLineId: string
    poLineNo: number
    sku?: string | null
    description: string
    orderedQuantity: string
    receivedQuantity: string
    invoicedByOthers: string
    invoicedQuantity: string
    poUnitPrice: string
    invoiceUnitPrice: string
    priceVariancePercent: string
    priceWithinTolerance: boolean
    poTaxRate: string
    invoiceTaxRate: string
  }[]
  exceptions: InvoiceException[]
}

export interface Task {
  id: string
  stepNo: number
  role: Role
  status: string
  comment?: string | null
  dueAt?: string | null
}
export interface WorkflowInstance {
  id: string
  entityType: string
  entityId: string
  entityRef: string
  status: string
  amount: string
  currency: string
  definitionName: string
  createdAt: string
  tasks: Task[]
}
export interface InboxItem {
  taskId: string
  instanceId: string
  entityType: 'REQUISITION' | 'PURCHASE_ORDER' | 'INVOICE'
  entityId: string
  entityRef: string
  stepNo: number
  role: Role
  amount: string
  currency: string
  submitterName: string
  dueAt?: string | null
  overdue: boolean
}
export interface WorkflowBand {
  name: string
  minAmount: string
  steps: { role: Role; deadlineHours: number }[]
}

export interface NotificationItem {
  id: string
  type: string
  title: string
  message: string
  entityType?: string | null
  entityId?: string | null
  read: boolean
  createdAt: string
}

export interface Attachment {
  id: string
  filename: string
  contentType: string
  sizeBytes: number
  uploadedByName?: string | null
  createdAt: string
}

export interface Organization {
  id: string
  legalName: string
  country: string
  currency: string
  timeZone: string
  taxId?: string | null
  address?: string | null
  contactEmail?: string | null
  contactPhone?: string | null
  segregationOfDuties: boolean
  allowNegativeStock: boolean
  requireMfa: boolean
  priceTolerancePercent: string
  status: string
  iban?: string | null
  bic?: string | null
  budgetBlocking: boolean
}
export interface Budget {
  id: string
  department: string
  year: number
  currency: string
  amount: string
  committed: string
  spent: string
  inApproval: string
  remaining: string
  usedPercent?: string | null
  unconverted: number
}
export interface ExchangeRate {
  id: string
  currency: string
  baseCurrency: string
  rateDate: string
  rate: string
  source: 'MANUAL' | 'ECB'
}
export interface BudgetCheck {
  department: string
  year: number
  currency: string
  budget?: string | null
  committed?: string | null
  spent?: string | null
  remaining?: string | null
  amount: string
  overBudget: boolean
  blocking: boolean
}
export interface PayableInvoice {
  invoiceId: string
  number: string
  supplierId: string
  supplierName?: string | null
  supplierInvoiceNumber: string
  dueDate: string
  currency: string
  grandTotal: string
  credited: string
  netPayable: string
  supplierIban?: string | null
  supplierBic?: string | null
  inRun?: string | null
}
export interface PaymentRunSummary {
  id: string
  number: string
  status: 'DRAFT' | 'CONFIRMED' | 'CANCELLED'
  executionDate: string
  currency: string
  total: string
  itemCount: number
  createdAt: string
}
export interface PaymentRun extends PaymentRunSummary {
  debtorName: string
  debtorIban: string
  debtorBic?: string | null
  createdBy: string
  createdByName?: string | null
  confirmedByName?: string | null
  confirmedAt?: string | null
  exportedAt?: string | null
  sepaAvailable: boolean
  items: { id: string; invoiceId: string; invoiceNumber: string; creditorName: string; creditorIban: string; creditorBic?: string | null; amount: string; remittance: string }[]
}
export interface AuditEntry {
  id: string
  userName?: string | null
  action: string
  entityType: string
  entityId?: string | null
  previous?: unknown
  updated?: unknown
  createdAt: string
}
export interface SessionInfo {
  id: string
  userAgent?: string | null
  ipAddress?: string | null
  createdAt: string
  lastUsedAt: string
  expiresAt: string
  current: boolean
}
export interface CreditNoteSummary {
  id: string
  number: string
  invoiceId: string
  invoiceNumber: string
  supplierName: string
  supplierCreditNumber: string
  creditDate: string
  reason: 'PRICE_CORRECTION' | 'RETURN' | 'DAMAGED' | 'OTHER'
  currency: string
  grandTotal: string
  status: 'DRAFT' | 'PENDING_APPROVAL' | 'APPROVED' | 'SETTLED' | 'CANCELLED'
}
export interface CreditNote extends CreditNoteSummary {
  subtotal: string
  taxTotal: string
  notes?: string | null
  createdBy: string
  createdByName?: string | null
  decidedByName?: string | null
  decisionComment?: string | null
  settlementReference?: string | null
  settledAt?: string | null
  lines: { id: string; lineNo: number; invoiceLineId: string; invoiceLineNo: number; description: string; quantity: string; unitPrice: string; taxRate: string; lineTotal: string }[]
}
export interface CreditableLine {
  invoiceLineId: string
  lineNo: number
  description: string
  invoicedQuantity: string
  unitPrice: string
  taxRate: string
  lineSubtotal: string
  creditedSubtotal: string
  remainingSubtotal: string
}
