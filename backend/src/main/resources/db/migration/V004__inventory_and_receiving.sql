ALTER TABLE organization ADD COLUMN allow_negative_stock BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE product (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  sku VARCHAR(64) NOT NULL,
  name VARCHAR(200) NOT NULL,
  description TEXT,
  category VARCHAR(64),
  unit VARCHAR(16) NOT NULL,
  barcode VARCHAR(64),
  reorder_threshold NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (reorder_threshold >= 0),
  preferred_supplier_id UUID,
  unit_cost NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (unit_cost >= 0),
  status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE','DISCONTINUED')),
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, id),
  FOREIGN KEY (tenant_id, preferred_supplier_id) REFERENCES supplier (tenant_id, id)
);
CREATE UNIQUE INDEX ux_product_sku ON product (tenant_id, lower(sku));
CREATE UNIQUE INDEX ux_product_barcode ON product (tenant_id, barcode) WHERE barcode IS NOT NULL;
CREATE INDEX ix_product_name ON product (tenant_id, lower(name));

CREATE TABLE warehouse (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  code VARCHAR(16) NOT NULL,
  name VARCHAR(200) NOT NULL,
  address VARCHAR(500),
  manager_id UUID REFERENCES app_user(id),
  status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE','INACTIVE')),
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, code),
  UNIQUE (tenant_id, id)
);

CREATE TABLE stock_level (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  warehouse_id UUID NOT NULL,
  product_id UUID NOT NULL,
  quantity NUMERIC(19,4) NOT NULL DEFAULT 0,
  reserved NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (reserved >= 0),
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, warehouse_id, product_id),
  FOREIGN KEY (tenant_id, warehouse_id) REFERENCES warehouse (tenant_id, id),
  FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);
CREATE INDEX ix_stock_product ON stock_level (tenant_id, product_id);

CREATE TABLE stock_movement (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  warehouse_id UUID NOT NULL,
  product_id UUID NOT NULL,
  type VARCHAR(24) NOT NULL CHECK (type IN ('GOODS_RECEIPT','TRANSFER_OUT','TRANSFER_IN','ADJUSTMENT','RESERVATION','RELEASE','CONSUMPTION')),
  quantity_delta NUMERIC(19,4) NOT NULL,
  reserved_delta NUMERIC(19,4) NOT NULL,
  quantity_after NUMERIC(19,4) NOT NULL,
  reserved_after NUMERIC(19,4) NOT NULL,
  unit_cost NUMERIC(19,4),
  reference_type VARCHAR(32),
  reference_id UUID,
  reason VARCHAR(500),
  user_id UUID NOT NULL,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  FOREIGN KEY (tenant_id, warehouse_id) REFERENCES warehouse (tenant_id, id),
  FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);
CREATE INDEX ix_movement_tenant_time ON stock_movement (tenant_id, created_at DESC);
CREATE INDEX ix_movement_product ON stock_movement (tenant_id, product_id, created_at DESC);

CREATE FUNCTION append_only() RETURNS trigger AS $$
BEGIN
  RAISE EXCEPTION '% is append-only', TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER trg_stock_movement_append_only BEFORE UPDATE OR DELETE ON stock_movement
  FOR EACH ROW EXECUTE FUNCTION append_only();

CREATE TABLE goods_receipt (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  number VARCHAR(32) NOT NULL,
  purchase_order_id UUID NOT NULL,
  warehouse_id UUID NOT NULL,
  delivery_note VARCHAR(100) NOT NULL,
  delivery_note_key VARCHAR(100) NOT NULL,
  receipt_date DATE NOT NULL,
  notes VARCHAR(1000),
  received_by UUID NOT NULL REFERENCES app_user(id),
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, number),
  UNIQUE (tenant_id, id),
  UNIQUE (tenant_id, purchase_order_id, delivery_note_key),
  FOREIGN KEY (tenant_id, purchase_order_id) REFERENCES purchase_order (tenant_id, id),
  FOREIGN KEY (tenant_id, warehouse_id) REFERENCES warehouse (tenant_id, id)
);
CREATE INDEX ix_receipt_po ON goods_receipt (tenant_id, purchase_order_id);

CREATE TABLE goods_receipt_line (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL,
  goods_receipt_id UUID NOT NULL,
  po_line_id UUID NOT NULL REFERENCES po_line(id),
  product_id UUID NOT NULL,
  line_no INT NOT NULL,
  received_quantity NUMERIC(19,4) NOT NULL CHECK (received_quantity > 0),
  damaged_quantity NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (damaged_quantity >= 0),
  rejected_quantity NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (rejected_quantity >= 0),
  CHECK (damaged_quantity + rejected_quantity <= received_quantity),
  FOREIGN KEY (tenant_id, goods_receipt_id) REFERENCES goods_receipt (tenant_id, id),
  FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);
CREATE INDEX ix_receipt_line_po_line ON goods_receipt_line (tenant_id, po_line_id);
