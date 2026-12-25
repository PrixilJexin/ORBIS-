package com.orbis.common;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Decimal-safe money arithmetic. Lines are rounded half-up to cents; document totals are sums of rounded lines. */
public final class Money {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private Money() {}

    public static BigDecimal round(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_UP); }
    public static BigDecimal lineSubtotal(BigDecimal qty, BigDecimal unitPrice) { return round(qty.multiply(unitPrice)); }
    public static BigDecimal lineTax(BigDecimal subtotal, BigDecimal ratePercent) { return round(subtotal.multiply(ratePercent).divide(HUNDRED)); }
}
