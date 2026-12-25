package com.orbis.fx;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;

/** Parses the European Central Bank's daily euro reference rates (eurofxref-daily.xml): 1 EUR = rate units of each currency. */
final class EcbRates {
    record Daily(LocalDate date, Map<String, BigDecimal> perEuro) {}

    private EcbRates() {}

    static Daily parse(InputStream in) {
        try {
            XMLInputFactory f = XMLInputFactory.newFactory();
            f.setProperty(XMLInputFactory.SUPPORT_DTD, false);                 // no DTDs, no external entities
            f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            f.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            XMLStreamReader r = f.createXMLStreamReader(in);
            LocalDate date = null;
            Map<String, BigDecimal> rates = new LinkedHashMap<>();
            while (r.hasNext()) {
                if (r.next() == XMLStreamConstants.START_ELEMENT && "Cube".equals(r.getLocalName())) {
                    String time = r.getAttributeValue(null, "time");
                    String cur = r.getAttributeValue(null, "currency");
                    String rate = r.getAttributeValue(null, "rate");
                    if (time != null && date == null) date = LocalDate.parse(time);
                    if (cur != null && rate != null && cur.matches("[A-Z]{3}")) {
                        BigDecimal v = new BigDecimal(rate);
                        if (v.signum() > 0) rates.put(cur, v);
                    }
                }
            }
            if (date == null || rates.isEmpty()) throw new IllegalArgumentException("no rates in the file");
            return new Daily(date, rates);
        } catch (javax.xml.stream.XMLStreamException e) {
            throw new IllegalArgumentException("not an ECB rates file: " + e.getMessage(), e);
        }
    }
}
