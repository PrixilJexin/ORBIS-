package com.orbis.storage;

import com.orbis.common.BusinessException;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

/**
 * Talks to clamd over TCP with the INSTREAM command. Fails closed: if clamd cannot be reached or answers anything
 * unexpected, the upload is refused (503) rather than stored unscanned.
 */
final class ClamAvScanner implements MalwareScanner {
    private static final Logger log = LoggerFactory.getLogger(ClamAvScanner.class);
    private static final int CHUNK = 64 * 1024;

    private final String host;
    private final int port;
    private final int timeoutMs;

    ClamAvScanner(String host, int port, int timeoutMs) {
        this.host = host;
        this.port = port;
        this.timeoutMs = timeoutMs;
    }

    @Override public boolean active() { return true; }

    @Override
    public String scan(byte[] data) {
        String reply;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            for (int off = 0; off < data.length; off += CHUNK) {
                int n = Math.min(CHUNK, data.length - off);
                out.writeInt(n);
                out.write(data, off, n);
            }
            out.writeInt(0);
            out.flush();
            reply = readReply(s.getInputStream());
        } catch (IOException e) {
            log.error("Virus scanner {}:{} unreachable: {}", host, port, e.toString());
            throw unavailable();
        }
        // "stream: OK", "stream: Eicar-Test-Signature FOUND", "INSTREAM size limit exceeded. ERROR"
        if (reply.endsWith(" OK")) return null;
        if (reply.endsWith(" FOUND")) return reply.substring(reply.indexOf(':') + 1, reply.length() - " FOUND".length()).trim();
        log.error("Unexpected virus scanner reply: {}", reply);
        throw unavailable();
    }

    private static String readReply(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1 && b != 0) {
            buf.write(b);
            if (buf.size() > 4096) break;
        }
        return buf.toString(StandardCharsets.US_ASCII).trim();
    }

    private static BusinessException unavailable() {
        return new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "SCANNER_UNAVAILABLE", "Uploads are temporarily unavailable because the virus scanner cannot be reached");
    }
}
