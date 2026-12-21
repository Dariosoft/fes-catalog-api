package com.friendlyeshop.catalog.client.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.friendlyeshop.catalog.exception.InvalidProductImageException;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class ImageNormalizerTest {

    private static final int ONE_MEGABYTE = 1_048_576;

    private final ImageNormalizer normalizer = new ImageNormalizer();

    @Test
    void alwaysStoresImagesAsWebpBelowOneMegabyte() throws IOException {
        byte[] source = image("png", 800, 600, false);

        NormalizedImage result = normalizer.normalize(file(source, "image/png"));

        assertThat(result.contentType()).isEqualTo("image/webp");
        assertThat(result.content().length).isLessThanOrEqualTo(ONE_MEGABYTE);
        assertThat(isWebp(result.content())).isTrue();
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(result.content()));
        assertThat(decoded.getWidth()).isEqualTo(800);
        assertThat(decoded.getHeight()).isEqualTo(600);
    }

    @Test
    void resizesLargeProductImagesToSixteenHundredPixels() throws IOException {
        byte[] source = image("jpg", 2400, 1200, false);

        NormalizedImage result = normalizer.normalize(file(source, "image/jpeg"));

        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(result.content()));
        assertThat(Math.max(decoded.getWidth(), decoded.getHeight())).isEqualTo(1600);
        assertThat(decoded.getWidth()).isEqualTo(1600);
        assertThat(decoded.getHeight()).isEqualTo(800);
    }

    @Test
    void keepsTransparencyWhenCompressingPng() throws IOException {
        byte[] source = image("png", 600, 400, true);

        NormalizedImage result = normalizer.normalize(file(source, "image/png"));

        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(result.content()));
        assertThat(decoded.getColorModel().hasAlpha()).isTrue();
        Color corner = new Color(decoded.getRGB(0, 0), true);
        assertThat(corner.getAlpha()).isZero();
    }

    @Test
    void acceptsWebpInputs() throws IOException {
        NormalizedImage first = normalizer.normalize(file(image("png", 2000, 1000, false), "image/png"));
        NormalizedImage second = normalizer.normalize(file(first.content(), "image/webp"));

        assertThat(second.contentType()).isEqualTo("image/webp");
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(second.content()));
        assertThat(Math.max(decoded.getWidth(), decoded.getHeight())).isEqualTo(1600);
    }

    @Test
    void rejectsInvalidImages() {
        MockMultipartFile corrupted = new MockMultipartFile("images", "photo.png", "image/png", "data".getBytes());

        assertThatThrownBy(() -> normalizer.normalize(corrupted))
                .isInstanceOf(InvalidProductImageException.class)
                .hasMessage(ImageNormalizer.INVALID_IMAGE_MESSAGE);
    }

    @Test
    void rejectsImagesStillTooHeavyAfterCompression() throws IOException {
        ImageNormalizer strict = new ImageNormalizer(64, 1600, 80);
        byte[] source = image("png", 200, 200, false);

        assertThatThrownBy(() -> strict.normalize(file(source, "image/png")))
                .isInstanceOf(InvalidProductImageException.class)
                .hasMessage(ImageNormalizer.TOO_HEAVY_MESSAGE);
    }

    private MockMultipartFile file(byte[] content, String contentType) {
        return new MockMultipartFile("images", "photo", contentType, content);
    }

    private byte[] image(String format, int width, int height, boolean transparent) throws IOException {
        BufferedImage image = new BufferedImage(width, height,
                transparent ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            if (transparent) {
                graphics.setColor(new Color(200, 100, 50, 255));
                graphics.fillRect(width / 4, height / 4, width / 2, height / 2);
            } else {
                graphics.setColor(new Color(40, 90, 180));
                graphics.fillRect(0, 0, width, height);
                graphics.setColor(Color.WHITE);
                graphics.fillOval(width / 4, height / 4, width / 2, height / 2);
            }
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, format, output);
        return output.toByteArray();
    }

    private boolean isWebp(byte[] content) {
        return content.length > 12
                && content[0] == 'R'
                && content[1] == 'I'
                && content[2] == 'F'
                && content[3] == 'F'
                && content[8] == 'W'
                && content[9] == 'E'
                && content[10] == 'B'
                && content[11] == 'P';
    }
}
