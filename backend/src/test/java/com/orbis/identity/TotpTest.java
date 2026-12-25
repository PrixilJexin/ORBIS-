package com.orbis.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class TotpTest {
    // RFC 6238 Appendix B, SHA-1 seed "12345678901234567890"; the RFC lists 8 digits, apps use the last 6.
    static final String SEED = Totp.base32("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    @Test void base32MatchesTheRfcSeedEncoding() {
        assertThat(SEED).isEqualTo("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
        assertThat(new String(Totp.unbase32(SEED), StandardCharsets.US_ASCII)).isEqualTo("12345678901234567890");
    }

    @Test void codesMatchTheRfcTestVectors() {
        assertThat(Totp.code(SEED, Totp.step(59))).isEqualTo("287082");
        assertThat(Totp.code(SEED, Totp.step(1111111109))).isEqualTo("081804");
        assertThat(Totp.code(SEED, Totp.step(1111111111))).isEqualTo("050471");
        assertThat(Totp.code(SEED, Totp.step(1234567890))).isEqualTo("005924");
        assertThat(Totp.code(SEED, Totp.step(2000000000))).isEqualTo("279037");
    }

    @Test void oneStepOfClockDriftIsToleratedButNotMore() {
        long now = 1_800_000_000L;
        long step = Totp.step(now);
        assertThat(Totp.verify(SEED, Totp.code(SEED, step - 1), now, null)).hasValue(step - 1);
        assertThat(Totp.verify(SEED, Totp.code(SEED, step + 1), now, null)).hasValue(step + 1);
        assertThat(Totp.verify(SEED, Totp.code(SEED, step - 2), now, null)).isEmpty();
        assertThat(Totp.verify(SEED, Totp.code(SEED, step + 2), now, null)).isEmpty();
    }

    @Test void aUsedStepCannotBeReplayed() {
        long now = 1_800_000_000L;
        long step = Totp.step(now);
        String code = Totp.code(SEED, step);
        assertThat(Totp.verify(SEED, code, now, step)).isEmpty();
        assertThat(Totp.verify(SEED, code, now, step - 1)).hasValue(step);
    }

    @Test void malformedCodesAreRejected() {
        assertThat(Totp.verify(SEED, "12345", 0, null)).isEmpty();
        assertThat(Totp.verify(SEED, "abcdef", 0, null)).isEmpty();
        assertThat(Totp.verify(SEED, null, 0, null)).isEmpty();
    }

    @Test void newSecretsAre160BitAndDistinct() {
        String a = Totp.newSecret();
        assertThat(Totp.unbase32(a)).hasSize(20);
        assertThat(a).isNotEqualTo(Totp.newSecret());
    }
}
