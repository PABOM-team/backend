package com.pabom.backend.global.storage;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration(proxyBeanMethods = false)
public class S3Config {

    @Bean
    S3Client s3Client(S3Properties properties) {
        return S3Client.builder()
                .region(Region.of(properties.region()))
                .build();
    }

    @Bean(defaultCandidate = false)
    S3Client uploadS3Client(S3Properties properties) {
        return S3Client.builder()
                .overrideConfiguration(config -> config.retryStrategy(strategy -> strategy.maxAttempts(2)))
                .region(Region.of(properties.region()))
                .build();
    }

    @Bean
    S3Presigner s3Presigner(S3Properties properties) {
        return S3Presigner.builder()
                .region(Region.of(properties.region()))
                .build();
    }
}
