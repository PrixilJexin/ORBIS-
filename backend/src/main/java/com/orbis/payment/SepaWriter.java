package com.orbis.payment;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

/**
 * SEPA credit transfer initiation, ISO 20022 pain.001.001.09 (EPC rulebook). One payment information block per run.
 * The message id is the run number, so a bank refuses the same file uploaded twice instead of paying twice.
 */
final class SepaWriter {
    static final String NS = "urn:iso:std:iso:20022:tech:xsd:pain.001.001.09";
    private static final DateTimeFormatter CREATED = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private SepaWriter() {}

    static byte[] write(PaymentRun run) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            XMLStreamWriter w = XMLOutputFactory.newFactory().createXMLStreamWriter(out, "UTF-8");
            w.writeStartDocument("UTF-8", "1.0");
            w.writeStartElement("Document");
            w.writeDefaultNamespace(NS);
            w.writeStartElement("CstmrCdtTrfInitn");

            w.writeStartElement("GrpHdr");
            text(w, "MsgId", sepaText(run.getNumber(), 35));
            text(w, "CreDtTm", CREATED.format(run.getCreatedAt().atOffset(ZoneOffset.UTC)));
            text(w, "NbOfTxs", String.valueOf(run.getItems().size()));
            text(w, "CtrlSum", amount(run.getTotal()));
            w.writeStartElement("InitgPty");
            text(w, "Nm", sepaText(run.getDebtorName(), 70));
            w.writeEndElement();
            w.writeEndElement();

            w.writeStartElement("PmtInf");
            text(w, "PmtInfId", sepaText(run.getNumber(), 35));
            text(w, "PmtMtd", "TRF");
            text(w, "BtchBookg", "true");
            text(w, "NbOfTxs", String.valueOf(run.getItems().size()));
            text(w, "CtrlSum", amount(run.getTotal()));
            w.writeStartElement("PmtTpInf");
            w.writeStartElement("SvcLvl");
            text(w, "Cd", "SEPA");
            w.writeEndElement();
            w.writeEndElement();
            w.writeStartElement("ReqdExctnDt");
            text(w, "Dt", run.getExecutionDate().toString());
            w.writeEndElement();
            w.writeStartElement("Dbtr");
            text(w, "Nm", sepaText(run.getDebtorName(), 70));
            w.writeEndElement();
            account(w, "DbtrAcct", run.getDebtorIban());
            agent(w, "DbtrAgt", run.getDebtorBic(), true);
            text(w, "ChrgBr", "SLEV");

            for (PaymentRunItem i : run.getItems()) {
                w.writeStartElement("CdtTrfTxInf");
                w.writeStartElement("PmtId");
                text(w, "EndToEndId", sepaText(i.getEndToEndId(), 35));
                w.writeEndElement();
                w.writeStartElement("Amt");
                w.writeStartElement("InstdAmt");
                w.writeAttribute("Ccy", run.getCurrency());
                w.writeCharacters(amount(i.getAmount()));
                w.writeEndElement();
                w.writeEndElement();
                agent(w, "CdtrAgt", i.getCreditorBic(), false);
                w.writeStartElement("Cdtr");
                text(w, "Nm", sepaText(i.getCreditorName(), 70));
                w.writeEndElement();
                account(w, "CdtrAcct", i.getCreditorIban());
                w.writeStartElement("RmtInf");
                text(w, "Ustrd", sepaText(i.getRemittance(), 140));
                w.writeEndElement();
                w.writeEndElement();
            }
            w.writeEndElement(); // PmtInf
            w.writeEndElement(); // CstmrCdtTrfInitn
            w.writeEndElement(); // Document
            w.writeEndDocument();
            w.close();
            return out.toByteArray();
        } catch (XMLStreamException e) {
            throw new IllegalStateException("Could not write the SEPA file", e);
        }
    }

    private static void text(XMLStreamWriter w, String name, String value) throws XMLStreamException {
        w.writeStartElement(name);
        w.writeCharacters(value);
        w.writeEndElement();
    }

    private static void account(XMLStreamWriter w, String name, String iban) throws XMLStreamException {
        w.writeStartElement(name);
        w.writeStartElement("Id");
        text(w, "IBAN", iban);
        w.writeEndElement();
        w.writeEndElement();
    }

    /** The debtor agent is mandatory in the schema: without a BIC it is "NOTPROVIDED" (IBAN-only, EPC). The creditor agent is left out. */
    private static void agent(XMLStreamWriter w, String name, String bic, boolean mandatory) throws XMLStreamException {
        if (bic == null && !mandatory) return;
        w.writeStartElement(name);
        w.writeStartElement("FinInstnId");
        if (bic != null) text(w, "BICFI", bic);
        else {
            w.writeStartElement("Othr");
            text(w, "Id", "NOTPROVIDED");
            w.writeEndElement();
        }
        w.writeEndElement();
        w.writeEndElement();
    }

    static String amount(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_UP).toPlainString(); }

    /** Reduces text to the SEPA Latin character set (a-z A-Z 0-9 / - ? : ( ) . , ' + space), transliterating umlauts and accents. */
    static String sepaText(String s, int max) {
        if (s == null) return "";
        String t = s.replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("Ä", "Ae").replace("Ö", "Oe").replace("Ü", "Ue").replace("ß", "ss")
                .replace("&", "+");
        t = Normalizer.normalize(t, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        t = t.replaceAll("[^A-Za-z0-9/\\-?:().,'+ ]", " ").replaceAll(" {2,}", " ").trim();
        if (t.isEmpty()) t = "-";
        // a leading or trailing slash, or "//", is not allowed in identifiers; harmless elsewhere
        t = t.replace("//", "/");
        if (t.length() > max) t = t.substring(0, max).trim();
        return new String(t.getBytes(StandardCharsets.US_ASCII), StandardCharsets.US_ASCII);
    }
}
