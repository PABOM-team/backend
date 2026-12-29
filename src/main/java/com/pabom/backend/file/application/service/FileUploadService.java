package com.pabom.backend.file.application.service;

import com.pabom.backend.file.application.command.UploadFileCommand;
import com.pabom.backend.file.application.port.FileStoragePort;
import com.pabom.backend.file.application.result.FileUploadResult;
import com.pabom.backend.file.domain.entity.File;
import com.pabom.backend.file.domain.error.FileErrorCode;
import com.pabom.backend.file.domain.repository.FileRepository;
import com.pabom.backend.global.error.BusinessException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@RequiredArgsConstructor
public class FileUploadService {

    static final long MAX_IMAGE_SIZE_BYTES = 50L * 1024 * 1024;
    public static final Duration DOWNLOAD_URL_VALIDITY = Duration.ofMinutes(10);
    private static final Map<String, String> CONTENT_TYPE_EXTENSIONS = Map.of(
            "image/jpeg", "jpg",
            "image/png", "png"
    );

    private final FileRepository fileRepository;
    private final FileStoragePort fileStoragePort;
    private final Clock clock;
    private final PhotoUsageService photoUsage;
    private final TransactionTemplate transactions;
    private final UploadRecoveryService recovery;

    @Transactional(propagation = Propagation.NEVER)
    public FileUploadResult upload(UploadFileCommand command) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Upload requires a transaction-free caller");
        }
        validateCommand(command);
        PreparedUpload prepared = transactions.execute(status -> {
            validateOwner(command);
            var metadata = inspectImage(command.content(), command.declaredContentType());
            String key = createStorageKey(command, metadata.contentType());
            recovery.reserve(key);
            return new PreparedUpload(key, metadata, clock.instant());
        });
        String storageKey = prepared.key();
        ImageMetadata metadata = prepared.metadata();
        uploadToStorage(storageKey, metadata.contentType(), command.content());
        try {
            return transactions.execute(status -> {
                validateOwner(command);
                recovery.finish(storageKey);
                return save(command, metadata, storageKey, prepared.uploadedAt());
            });
        } catch (RuntimeException exception) {
            recovery.compensate(storageKey);
            throw exception;
        }
    }

    private void validateOwner(UploadFileCommand command) {
        photoUsage.lockOwner(command.ownerId());
        photoUsage.validateUpload(command.ownerId(), command.purpose(), command.replacesPhotoId());
    }

    private FileUploadResult save(UploadFileCommand command, ImageMetadata metadata, String storageKey,
            Instant uploadedAt) {
        File file = File.temporary(
                command.ownerId(),
                command.purpose(),
                metadata.contentType(),
                command.content().length,
                metadata.width(),
                metadata.height(),
                storageKey,
                uploadedAt
        );
        file.restrictToReplacement(command.replacesPhotoId());
        file = fileRepository.save(file);
        String url = fileStoragePort.createDownloadUrl(storageKey, DOWNLOAD_URL_VALIDITY);
        return new FileUploadResult(
                file.getId(),
                file.getPurpose(),
                file.getContentType(),
                file.getSizeBytes(),
                file.getWidth(),
                file.getHeight(),
                url,
                file.getStatus(),
                file.getTempExpiresAt()
        );
    }

    private void validateCommand(UploadFileCommand command) {
        if (command.purpose() == null || !command.purpose().isUploadSupported()) {
            throw new BusinessException(FileErrorCode.UNSUPPORTED_FILE_PURPOSE);
        }
        if (command.content() == null || command.content().length == 0) {
            throw new BusinessException(FileErrorCode.INVALID_FILE_FORMAT);
        }
        if (command.content().length > MAX_IMAGE_SIZE_BYTES) {
            throw new BusinessException(FileErrorCode.FILE_TOO_LARGE);
        }
    }

    private ImageMetadata inspectImage(byte[] content, String declaredContentType) {
        String normalizedContentType = normalizeContentType(declaredContentType);
        if (!CONTENT_TYPE_EXTENSIONS.containsKey(normalizedContentType)) {
            throw new BusinessException(FileErrorCode.INVALID_FILE_FORMAT);
        }
        try (var input = new ByteArrayInputStream(content);
                var stream = ImageIO.createImageInputStream(input)) {
            if (stream == null) {
                throw new BusinessException(FileErrorCode.INVALID_FILE_FORMAT);
            }
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                throw new BusinessException(FileErrorCode.INVALID_FILE_FORMAT);
            }
            var reader = readers.next();
            try {
                String detectedContentType = switch (reader.getFormatName().toLowerCase(Locale.ROOT)) {
                    case "jpeg", "jpg" -> "image/jpeg";
                    case "png" -> "image/png";
                    default -> throw new BusinessException(FileErrorCode.INVALID_FILE_FORMAT);
                };
                if (!normalizedContentType.equals(detectedContentType)) {
                    throw new BusinessException(FileErrorCode.INVALID_FILE_FORMAT);
                }
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0) {
                    throw new BusinessException(FileErrorCode.INVALID_FILE_FORMAT);
                }
                return new ImageMetadata(detectedContentType, width, height);
            } finally {
                reader.dispose();
            }
        } catch (IOException exception) {
            throw new BusinessException(FileErrorCode.INVALID_FILE_FORMAT, exception);
        }
    }

    private String normalizeContentType(String contentType) {
        if (contentType == null) {
            return "";
        }
        int parametersStart = contentType.indexOf(';');
        String value = parametersStart >= 0 ? contentType.substring(0, parametersStart) : contentType;
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private String createStorageKey(UploadFileCommand command, String contentType) {
        return "files/%d/%s/%s.%s".formatted(
                command.ownerId(),
                command.purpose().name().toLowerCase(Locale.ROOT),
                UUID.randomUUID(),
                CONTENT_TYPE_EXTENSIONS.get(contentType)
        );
    }

    private void uploadToStorage(String storageKey, String contentType, byte[] content) {
        try {
            fileStoragePort.upload(storageKey, contentType, content);
        } catch (RuntimeException exception) {
            throw new BusinessException(FileErrorCode.FILE_UPLOAD_FAILED, exception);
        }
    }

    private record PreparedUpload(String key, ImageMetadata metadata, Instant uploadedAt) {}

    private record ImageMetadata(String contentType, int width, int height) {
    }
}
