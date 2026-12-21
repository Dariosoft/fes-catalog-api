package com.friendlyeshop.catalog.client.storage;

import com.friendlyeshop.catalog.model.dto.in.ProductImageContentDetails;
import com.friendlyeshop.catalog.config.StorageProperties;
import com.friendlyeshop.catalog.exception.StorageUnavailableException;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
public class MinioImageStorage implements ImageStorage {

    private static final Logger LOGGER = LoggerFactory.getLogger(MinioImageStorage.class);

    private static final String OBJECT_KEY_PATTERN = "products/%s/%s";

    private final MinioClient minioClient;

    private final StorageProperties properties;

    private final ImageNormalizer imageNormalizer;

    public MinioImageStorage(MinioClient minioClient, StorageProperties properties,
            ImageNormalizer imageNormalizer) {
        this.minioClient = minioClient;
        this.properties = properties;
        this.imageNormalizer = imageNormalizer;
    }

    @Override
    public StoredImage store(UUID productId, UUID imageId, MultipartFile file) {
        String objectKey = OBJECT_KEY_PATTERN.formatted(productId, imageId);
        NormalizedImage normalized = imageNormalizer.normalize(file);
        try (InputStream input = new ByteArrayInputStream(normalized.content())) {
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(properties.bucket())
                    .object(objectKey)
                    .contentType(normalized.contentType())
                    .stream(input, normalized.content().length, -1)
                    .build());
        } catch (Exception exception) {
            throw new StorageUnavailableException("No se pudo almacenar la imagen del producto", exception);
        }
        return new StoredImage(objectKey, normalized.contentType());
    }

    @Override
    public ProductImageContentDetails load(String objectKey) {
        try {
            StatObjectResponse stat = minioClient.statObject(StatObjectArgs.builder()
                    .bucket(properties.bucket())
                    .object(objectKey)
                    .build());
            InputStream stream = minioClient.getObject(GetObjectArgs.builder()
                    .bucket(properties.bucket())
                    .object(objectKey)
                    .build());
            return ProductImageContentDetails.from(stream, stat.contentType());
        } catch (Exception exception) {
            throw new StorageUnavailableException("No se pudo leer la imagen del producto", exception);
        }
    }

    @Override
    public void delete(String objectKey) {
        try {
            minioClient.removeObject(RemoveObjectArgs.builder()
                    .bucket(properties.bucket())
                    .object(objectKey)
                    .build());
        } catch (Exception exception) {
            LOGGER.warn("Could not delete product image object '{}' from storage", objectKey, exception);
        }
    }
}
