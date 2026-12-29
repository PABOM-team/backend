package com.pabom.backend.file.infrastructure.storage;

import com.pabom.backend.file.application.port.FileStoragePort;
import com.pabom.backend.global.storage.S3Properties;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

@Component
public class S3FileStorageAdapter implements FileStoragePort {

    private final S3Client s3Client;
    private final S3Client uploadClient;
    private final S3Presigner s3Presigner;
    private final S3Properties properties;

    public S3FileStorageAdapter(S3Client s3Client, @Qualifier("uploadS3Client") S3Client uploadClient,
            S3Presigner s3Presigner, S3Properties properties) {
        this.s3Client = s3Client;
        this.uploadClient = uploadClient;
        this.s3Presigner = s3Presigner;
        this.properties = properties;
    }

    @Override
    public void upload(String storageKey, String contentType, byte[] content) {
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(properties.bucket())
                .key(storageKey)
                .contentType(contentType)
                .contentLength((long) content.length)
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(5))
                        .apiCallAttemptTimeout(Duration.ofSeconds(2)))
                .build();
        uploadClient.putObject(request, RequestBody.fromBytes(content));
    }

    @Override
    public String createDownloadUrl(String storageKey, Duration validity) {
        GetObjectRequest objectRequest = GetObjectRequest.builder()
                .bucket(properties.bucket())
                .key(storageKey)
                .build();
        GetObjectPresignRequest request = GetObjectPresignRequest.builder()
                .signatureDuration(validity)
                .getObjectRequest(objectRequest)
                .build();
        return s3Presigner.presignGetObject(request).url().toExternalForm();
    }

    @Override
    public void delete(String storageKey) {
        s3Client.deleteObject(DeleteObjectRequest.builder()
                .bucket(properties.bucket())
                .key(storageKey)
                // 삭제 중 보유하는 DB 행 잠금 시간이 네트워크 장애에 따라 길어지지 않도록 제한한다.
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(15))
                        .apiCallAttemptTimeout(Duration.ofSeconds(5)))
                .build());
    }
}
