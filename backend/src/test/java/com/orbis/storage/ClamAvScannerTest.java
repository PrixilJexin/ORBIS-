package com.orbis.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.orbis.common.BusinessException;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Speaks the clamd INSTREAM protocol from the server side, so framing and verdict handling are both checked. */
class ClamAvScannerTest {

    /** Starts a one-shot fake clamd; the reply is chosen from the bytes it received. */
    static int fakeClamd(Function<byte[], String> verdict, AtomicReference<byte[]> received) throws Exception {
        ServerSocket server = new ServerSocket(0);
        Thread t = new Thread(() -> {
            try (server; Socket s = server.accept()) {
                DataInputStream in = new DataInputStream(s.getInputStream());
                byte[] cmd = new byte[10];
                in.readFully(cmd);
                assertThat(new String(cmd, StandardCharsets.US_ASCII)).isEqualTo("zINSTREAM\0");
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                for (int n; (n = in.readInt()) > 0; ) { byte[] chunk = new byte[n]; in.readFully(chunk); body.write(chunk); }
                received.set(body.toByteArray());
                s.getOutputStream().write((verdict.apply(body.toByteArray()) + "\0").getBytes(StandardCharsets.US_ASCII));
            } catch (Exception ignored) { }
        });
        t.setDaemon(true);
        t.start();
        return server.getLocalPort();
    }

    @Test
    void cleanFilesPassAndLargeFilesAreChunkedIntact() throws Exception {
        byte[] data = new byte[200_000];   // more than three 64 KiB chunks
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i * 31);
        AtomicReference<byte[]> got = new AtomicReference<>();
        int port = fakeClamd(b -> "stream: OK", got);
        assertThat(new ClamAvScanner("127.0.0.1", port, 5000).scan(data)).isNull();
        assertThat(got.get()).isEqualTo(data);
    }

    @Test
    void infectedFilesReportTheSignature() throws Exception {
        int port = fakeClamd(b -> "stream: Eicar-Test-Signature FOUND", new AtomicReference<>());
        assertThat(new ClamAvScanner("127.0.0.1", port, 5000).scan("x".getBytes())).isEqualTo("Eicar-Test-Signature");
    }

    @Test
    void anUnreachableScannerRefusesTheUpload() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) { closedPort = s.getLocalPort(); }
        assertThatThrownBy(() -> new ClamAvScanner("127.0.0.1", closedPort, 2000).scan("x".getBytes()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("virus scanner");
    }

    @Test
    void anUnexpectedReplyFailsClosed() throws Exception {
        int port = fakeClamd(b -> "INSTREAM size limit exceeded. ERROR", new AtomicReference<>());
        assertThatThrownBy(() -> new ClamAvScanner("127.0.0.1", port, 5000).scan("x".getBytes())).isInstanceOf(BusinessException.class);
    }
}
