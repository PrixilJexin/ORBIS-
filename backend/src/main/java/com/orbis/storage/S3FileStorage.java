package com.orbis.storage;

import com.orbis.common.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

/** S3-compatible implementation (AWS S3 in production, S3Mock locally). */
public class S3FileStorage implements FileStorage {
    private static final Logger log = LoggerFactory.getLogger(S3FileStorage.class);
    private final S3Client s3;
    private final String bucket;

    public S3FileStorage(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    @Override
    public void put(String key, byte[] data, String contentType) {
        PutObjectRequest req = PutObjectRequest.builder().bucket(bucket).key(key).contentType(contentType).build();
        try {
            try {
                s3.putObject(req, RequestBody.fromBytes(data));
            } catch (NoSuchBucketException e) {
                // First use against a fresh environment: create the bucket once and retry.
                s3.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
                s3.putObject(req, RequestBody.fromBytes(data));
            }
        } catch (RuntimeException e) {
            log.error("Object storage write failed", e);
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_UNAVAILABLE", "File storage is currently unavailable");
        }
    }

    @Override
    public byte[] get(String key) {
        try {
            return s3.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(key).build()).asByteArray();
        } catch (NoSuchKeyException e) {
            throw BusinessException.notFound("File");
        } catch (RuntimeException e) {
            log.error("Object storage read failed", e);
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_UNAVAILABLE", "File storage is currently unavailable");
        }
    }

    @Override
    public void delete(String key) {
        try {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
        } catch (RuntimeException e) {
            log.warn("Object storage delete failed for a stored file; the object may be orphaned", e);
        }
    }
}
