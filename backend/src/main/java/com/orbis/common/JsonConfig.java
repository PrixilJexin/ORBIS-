package com.orbis.common;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.Module;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import java.io.IOException;
import java.math.BigDecimal;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Decimals (money, quantities, rates, percentages) are written as exact strings such as "59.50", never as JSON
 * numbers: JavaScript and many JSON libraries read numbers as binary floating point, which cannot hold every decimal
 * amount and drops trailing zeros. Requests accept both forms.
 */
@Configuration
public class JsonConfig {
    @Bean
    Module decimalsAsStrings() {
        SimpleModule m = new SimpleModule("orbis-decimals");
        m.addSerializer(BigDecimal.class, new JsonSerializer<>() {
            @Override public void serialize(BigDecimal v, JsonGenerator g, SerializerProvider p) throws IOException { g.writeString(v.toPlainString()); }
        });
        return m;
    }
}
