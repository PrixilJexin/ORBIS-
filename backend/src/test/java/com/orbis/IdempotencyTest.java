package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orbis.common.IdempotencyStore;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.util.LinkedMultiValueMap;

class IdempotencyTest extends ProcurementTestBase {

    @Autowired IdempotencyStore store;

    private ResponseEntity<JsonNode> post(Login who, String path, Object body, String key) {
        HttpHeaders h = bearer(who.token());
        if (key != null) h.set("Idempotency-Key", key);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, h), JsonNode.class);
    }

    private long suppliers(Login who) { return call(HttpMethod.GET, "/api/v1/suppliers?size=1", who.token(), null).getBody().get("totalElements").asLong(); }

    @Test
    void aRetryWithTheSameKeyReplaysTheFirstResponseWithoutActingTwice() {
        Team t = team();
        Map<String, Object> body = supplierBody("Retry GmbH");
        String key = "create-supplier-" + uniq();

        var first = post(t.pm(), "/api/v1/suppliers", body, key);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(first.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        var again = post(t.pm(), "/api/v1/suppliers", body, key);
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(again.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(again.getBody().get("id").asText()).isEqualTo(first.getBody().get("id").asText());
        assertThat(again.getBody().get("code").asText()).isEqualTo(first.getBody().get("code").asText());
        assertThat(suppliers(t.pm())).isEqualTo(1);

        // without a key the same request is simply executed again (no duplicate detection by name)
        assertThat(post(t.pm(), "/api/v1/suppliers", body, null).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(suppliers(t.pm())).isEqualTo(2);
    }

    @Test
    void theSameKeyForADifferentRequestIsRefused() {
        Team t = team();
        String key = "k-" + uniq();
        assertThat(post(t.pm(), "/api/v1/suppliers", supplierBody("One"), key).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        var other = post(t.pm(), "/api/v1/suppliers", supplierBody("Two"), key);
        assertThat(other.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(other.getBody().get("code").asText()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(suppliers(t.pm())).isEqualTo(1);

        var bad = post(t.pm(), "/api/v1/suppliers", supplierBody("Three"), "has space");
        assertThat(bad.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(bad.getBody().get("code").asText()).isEqualTo("INVALID_IDEMPOTENCY_KEY");
    }

    @Test
    void keysBelongToTheUserWhoSentThem() {
        Team t = team();
        Login otherPm = addUser(t.owner(), "PROCUREMENT_MANAGER");
        Map<String, Object> body = supplierBody("Shared Key AG");
        var mine = post(t.pm(), "/api/v1/suppliers", body, "same-key");
        var theirs = post(otherPm, "/api/v1/suppliers", body, "same-key");
        assertThat(theirs.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(theirs.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        assertThat(theirs.getBody().get("id").asText()).isNotEqualTo(mine.getBody().get("id").asText());
    }

    @Test
    void refusalsThatSayNothingAboutTheResultAreNotKept_businessErrorsAre() {
        Team t = team();
        // no permission: 403 is not stored, so the key stays free
        var denied = post(t.emp(), "/api/v1/suppliers", supplierBody("Nope"), "k-denied");
        assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        Integer kept = jdbc.queryForObject("SELECT count(*) FROM idempotency_record WHERE user_id = ?", Integer.class, t.emp().userId());
        assertThat(kept).isZero();

        // a business-rule refusal is the result of the request and is replayed as such
        Map<String, Object> dup = supplierBody("Dup");
        dup.put("code", "DUP-" + uniq());
        assertThat(post(t.pm(), "/api/v1/suppliers", dup, null).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        var conflict = post(t.pm(), "/api/v1/suppliers", dup, "k-dup");
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        var replayed = post(t.pm(), "/api/v1/suppliers", dup, "k-dup");
        assertThat(replayed.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(replayed.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(replayed.getBody().get("code").asText()).isEqualTo(conflict.getBody().get("code").asText());
    }

    @Test
    void simultaneousRetriesCreateExactlyOneRecord() throws Exception {
        Team t = team();
        Map<String, Object> body = supplierBody("Race Ltd");
        ExecutorService pool = Executors.newFixedThreadPool(6);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<ResponseEntity<JsonNode>>> futures = new ArrayList<>();
        for (int i = 0; i < 6; i++) futures.add(pool.submit(() -> { go.await(); return post(t.pm(), "/api/v1/suppliers", body, "race-key"); }));
        go.countDown();
        List<Integer> codes = new ArrayList<>();
        for (var f : futures) codes.add(f.get(30, TimeUnit.SECONDS).getStatusCode().value());
        pool.shutdown();
        assertThat(codes).contains(201).allMatch(c -> c == 201 || c == 409);
        assertThat(suppliers(t.pm())).isEqualTo(1);
    }

    @Test
    void anUnfinishedRequestBlocksRetriesUntilItIsStale() {
        Team t = team();
        UUID user = t.pm().userId();
        String key = "stuck-" + uniq();
        assertThat(store.claim(user, t.pm().tenantId(), key, "a".repeat(64), "POST", "/api/v1/x").outcome()).isEqualTo(IdempotencyStore.Outcome.RESERVED);
        assertThat(store.claim(user, t.pm().tenantId(), key, "a".repeat(64), "POST", "/api/v1/x").outcome()).isEqualTo(IdempotencyStore.Outcome.IN_PROGRESS);
        // the server died mid-request: after the stale period a retry may take over
        jdbc.update("UPDATE idempotency_record SET created_at = now() - interval '10 minutes' WHERE user_id = ? AND idem_key = ?", user, key);
        assertThat(store.claim(user, t.pm().tenantId(), key, "a".repeat(64), "POST", "/api/v1/x").outcome()).isEqualTo(IdempotencyStore.Outcome.RESERVED);
        // expired records no longer count
        store.complete(user, key, 201, "application/json", "{}".getBytes(StandardCharsets.UTF_8));
        assertThat(store.claim(user, t.pm().tenantId(), key, "b".repeat(64), "POST", "/api/v1/x").outcome()).isEqualTo(IdempotencyStore.Outcome.MISMATCH);
        jdbc.update("UPDATE idempotency_record SET expires_at = now() - interval '1 second' WHERE user_id = ? AND idem_key = ?", user, key);
        assertThat(store.claim(user, t.pm().tenantId(), key, "b".repeat(64), "POST", "/api/v1/x").outcome()).isEqualTo(IdempotencyStore.Outcome.RESERVED);
    }

    @Test
    void multipartUploadsAreCoveredToo() {
        Team t = team();
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(t.pm().token());
        h.setContentType(MediaType.MULTIPART_FORM_DATA);
        h.set("Idempotency-Key", "import-" + uniq());
        byte[] csv = "code,legalName,country\nIMP-1,Imported One,DE\nIMP-2,Imported Two,DE\n".getBytes(StandardCharsets.UTF_8);
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("file", new ByteArrayResource(csv) { @Override public String getFilename() { return "s.csv"; } });
        var first = rest.exchange("/api/v1/suppliers/import?dryRun=false", HttpMethod.POST, new HttpEntity<>(body, h), JsonNode.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody().get("imported").asInt()).isEqualTo(2);
        var again = rest.exchange("/api/v1/suppliers/import?dryRun=false", HttpMethod.POST, new HttpEntity<>(body, h), JsonNode.class);
        assertThat(again.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(again.getBody().get("imported").asInt()).isEqualTo(2);
        assertThat(suppliers(t.pm())).isEqualTo(2);
    }
}
