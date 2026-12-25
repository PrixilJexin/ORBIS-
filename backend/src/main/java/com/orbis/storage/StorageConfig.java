package com.orbis.storage;

import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

@Configuration
class StorageConfig {
    @Bean(destroyMethod = "close")
    S3Client s3Client(@Value("${orbis.storage.endpoint:}") String endpoint, @Value("${orbis.storage.region}") String region,
                      @Value("${orbis.storage.access-key:}") String accessKey, @Value("${orbis.storage.secret-key:}") String secretKey) {
        // Static keys only for S3-compatible endpoints (local/dev); on AWS the default chain (IAM role) is used.
        AwsCredentialsProvider creds = accessKey.isBlank() ? DefaultCredentialsProvider.builder().build()
                : StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
        var b = S3Client.builder()
                .region(Region.of(region))
                .credentialsProvider(creds)
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED);
        if (!endpoint.isBlank()) {
            b.endpointOverride(URI.create(endpoint)).serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build());
        }
        return b.build();
    }

    @Bean
    MalwareScanner malwareScanner(@Value("${orbis.storage.clamav.host:}") String host, @Value("${orbis.storage.clamav.port:3310}") int port,
                                  @Value("${orbis.storage.clamav.timeout-ms:30000}") int timeoutMs) {
        if (!host.isBlank()) return new ClamAvScanner(host, port, timeoutMs);
        org.slf4j.LoggerFactory.getLogger(StorageConfig.class).warn("ORBIS_CLAMAV_HOST is not set: uploaded documents are NOT scanned for malware");
        return new MalwareScanner() {
            @Override public String scan(byte[] data) { return null; }
            @Override public boolean active() { return false; }
        };
    }

    @Bean
    FileStorage fileStorage(S3Client s3, @Value("${orbis.storage.bucket}") String bucket) {
        return new S3FileStorage(s3, bucket);
    }
}
