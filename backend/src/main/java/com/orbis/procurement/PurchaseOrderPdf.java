package com.orbis.procurement;

import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.orbis.supplier.SupplierDtos.SupplierRef;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;

/** Renders a purchase order as a simple A4 PDF. */
final class PurchaseOrderPdf {
    private PurchaseOrderPdf() {}

    static byte[] render(PurchaseOrder po, SupplierRef supplier, String organizationName) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 40, 40, 40, 40);
        PdfWriter.getInstance(doc, out);
        doc.open();
        Font title = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 18);
        Font bold = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10);
        Font normal = FontFactory.getFont(FontFactory.HELVETICA, 10);

        doc.add(new Paragraph("PURCHASE ORDER " + po.getNumber(), title));
        doc.add(new Paragraph(organizationName, normal));
        doc.add(new Paragraph(" "));
        doc.add(new Paragraph("Supplier: " + supplier.legalName() + " (" + supplier.code() + ")", bold));
        if (supplier.address() != null) doc.add(new Paragraph(supplier.address(), normal));
        if (supplier.vatId() != null) doc.add(new Paragraph("VAT ID: " + supplier.vatId(), normal));
        doc.add(new Paragraph(" "));
        doc.add(new Paragraph("Order date: " + po.getOrderDate() + "    Expected delivery: "
                + (po.getExpectedDeliveryDate() == null ? "-" : po.getExpectedDeliveryDate()), normal));
        doc.add(new Paragraph("Delivery address: " + (po.getDeliveryAddress() == null ? "-" : po.getDeliveryAddress()), normal));
        doc.add(new Paragraph("Payment terms: " + (po.getPaymentTerms() == null ? "-" : po.getPaymentTerms()) + "    Status: " + po.getStatus(), normal));
        doc.add(new Paragraph(" "));

        PdfPTable t = new PdfPTable(new float[] {0.6f, 4f, 1.2f, 1.6f, 1f, 1.8f});
        t.setWidthPercentage(100);
        for (String h : new String[] {"#", "Description", "Qty", "Unit price", "Tax %", "Line total"}) t.addCell(cell(h, bold, true));
        po.getLines().forEach(l -> {
            t.addCell(cell(String.valueOf(l.getLineNo()), normal, false));
            t.addCell(cell(l.getDescription() + (l.getSku() == null ? "" : " [" + l.getSku() + "]"), normal, false));
            t.addCell(cell(l.getQuantity().stripTrailingZeros().toPlainString(), normal, false));
            t.addCell(cell(l.getUnitPrice().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(), normal, false));
            t.addCell(cell(l.getTaxRate().stripTrailingZeros().toPlainString(), normal, false));
            t.addCell(cell(l.getLineTotal().toPlainString(), normal, false));
        });
        doc.add(t);
        doc.add(new Paragraph(" "));
        doc.add(totalLine("Subtotal", po.getSubtotal(), po.getCurrency(), normal));
        doc.add(totalLine("Tax", po.getTaxTotal(), po.getCurrency(), normal));
        doc.add(totalLine("Total", po.getGrandTotal(), po.getCurrency(), bold));
        doc.close();
        return out.toByteArray();
    }

    private static PdfPCell cell(String text, Font f, boolean header) {
        PdfPCell c = new PdfPCell(new Phrase(text, f));
        c.setPadding(4);
        if (header) c.setBackgroundColor(new java.awt.Color(230, 232, 236));
        return c;
    }

    private static Paragraph totalLine(String label, BigDecimal v, String currency, Font f) {
        Paragraph p = new Paragraph(label + ": " + v.toPlainString() + " " + currency, f);
        p.setAlignment(Element.ALIGN_RIGHT);
        return p;
    }
}
