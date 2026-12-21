package com.friendlyeshop.catalog.client.storage;

import com.friendlyeshop.catalog.exception.InvalidProductImageException;
import com.luciad.imageio.webp.CompressionType;
import com.luciad.imageio.webp.WebPReadParam;
import com.luciad.imageio.webp.WebPWriteParam;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import net.coobird.thumbnailator.Thumbnails;
import net.coobird.thumbnailator.util.exif.ExifFilterUtils;
import net.coobird.thumbnailator.util.exif.ExifUtils;
import net.coobird.thumbnailator.util.exif.Orientation;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
public class ImageNormalizer {
    public static final String CONTENT_TYPE = "image/webp";

    static final long MAX_OUTPUT_BYTES = 1_048_576L;

    static final String INVALID_IMAGE_MESSAGE = "La imagen no es válida.";

    static final String TOO_HEAVY_MESSAGE =
            "La imagen es demasiado pesada: incluso comprimida supera 1 MB.";

    private static final int MAX_DIMENSION = 1600;

    private static final int MIN_DIMENSION = 320;

    private static final int INITIAL_QUALITY = 80;

    private static final int MIN_QUALITY = 50;

    private static final int QUALITY_STEP = 10;

    private static final int RESTART_QUALITY = 75;

    private static final double SCALE_STEP = 0.8;

    private static final long MAX_SOURCE_PIXELS = 48_000_000L;

    private final long maxOutputBytes;

    private final int maxDimension;

    private final int initialQuality;

    public ImageNormalizer() {
        this(MAX_OUTPUT_BYTES, MAX_DIMENSION, INITIAL_QUALITY);
    }

    ImageNormalizer(long maxOutputBytes, int maxDimension, int initialQuality) {
        this.maxOutputBytes = maxOutputBytes;
        this.maxDimension = maxDimension;
        this.initialQuality = initialQuality;
    }

    public NormalizedImage normalize(MultipartFile file) {
        try {
            return new NormalizedImage(compress(file.getBytes()), CONTENT_TYPE);
        } catch (IOException exception) {
            throw new InvalidProductImageException(INVALID_IMAGE_MESSAGE);
        }
    }

    private byte[] compress(byte[] content) throws IOException {
        BufferedImage image = prepare(decode(content));
        int quality = initialQuality;
        int currentMax = Math.max(image.getWidth(), image.getHeight());
        while (true) {
            byte[] encoded = encodeWebp(image, quality);
            if (encoded.length <= maxOutputBytes) {
                return encoded;
            }
            if (quality > MIN_QUALITY) {
                quality = Math.max(MIN_QUALITY, quality - QUALITY_STEP);
                continue;
            }
            if (currentMax <= MIN_DIMENSION) {
                break;
            }
            currentMax = Math.max(MIN_DIMENSION, (int) Math.round(currentMax * SCALE_STEP));
            image = resize(image, currentMax);
            quality = Math.min(initialQuality, RESTART_QUALITY);
        }
        throw new InvalidProductImageException(TOO_HEAVY_MESSAGE);
    }

    private BufferedImage decode(byte[] content) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            if (input == null) {
                throw new InvalidProductImageException(INVALID_IMAGE_MESSAGE);
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new InvalidProductImageException(INVALID_IMAGE_MESSAGE);
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if ((long) width * height > MAX_SOURCE_PIXELS) {
                    throw new InvalidProductImageException(TOO_HEAVY_MESSAGE);
                }
                Orientation orientation = readOrientation(reader);
                ImageReadParam readParam = reader.getDefaultReadParam();
                int maxSide = Math.max(width, height);
                configureReadParam(reader, readParam, width, height, maxSide);
                BufferedImage image = reader.read(0, readParam);
                if (image == null) {
                    throw new InvalidProductImageException(INVALID_IMAGE_MESSAGE);
                }
                return applyOrientation(image, orientation);
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException exception) {
            throw new InvalidProductImageException(INVALID_IMAGE_MESSAGE);
        }
    }

    private void configureReadParam(ImageReader reader, ImageReadParam readParam,
            int width, int height, int maxSide) {
        if (readParam instanceof WebPReadParam webpParam && maxSide > maxDimension) {
            double scale = (double) maxDimension / maxSide;
            webpParam.setUseScaling(true);
            webpParam.setScaledWidth(Math.max(1, (int) Math.round(width * scale)));
            webpParam.setScaledHeight(Math.max(1, (int) Math.round(height * scale)));
            return;
        }
        if (maxSide > maxDimension * 2 && isJpeg(reader)) {
            int period = (int) Math.ceil((double) maxSide / (maxDimension * 2));
            readParam.setSourceSubsampling(period, period, 0, 0);
        }
    }

    private Orientation readOrientation(ImageReader reader) {
        if (!isJpeg(reader)) {
            return Orientation.TOP_LEFT;
        }
        try {
            Orientation orientation = ExifUtils.getExifOrientation(reader, 0);
            return orientation == null ? Orientation.TOP_LEFT : orientation;
        } catch (IOException | RuntimeException exception) {
            return Orientation.TOP_LEFT;
        }
    }

    private boolean isJpeg(ImageReader reader) {
        try {
            String format = reader.getFormatName();
            return "jpeg".equalsIgnoreCase(format) || "jpg".equalsIgnoreCase(format);
        } catch (IOException exception) {
            return false;
        }
    }

    private BufferedImage applyOrientation(BufferedImage image, Orientation orientation) {
        if (orientation == null || orientation == Orientation.TOP_LEFT) {
            return image;
        }
        return ExifFilterUtils.getFilterForOrientation(orientation).apply(image);
    }

    private BufferedImage prepare(BufferedImage source) {
        return toStandardType(resize(source, maxDimension));
    }

    private BufferedImage resize(BufferedImage image, int maxSize) {
        int width = image.getWidth();
        int height = image.getHeight();
        if (Math.max(width, height) <= maxSize) {
            return image;
        }
        try {
            return Thumbnails.of(image)
                    .size(maxSize, maxSize)
                    .keepAspectRatio(true)
                    .asBufferedImage();
        } catch (IOException exception) {
            throw new InvalidProductImageException(INVALID_IMAGE_MESSAGE);
        }
    }

    private BufferedImage toStandardType(BufferedImage source) {
        boolean hasAlpha = source.getColorModel().hasAlpha();
        int type = hasAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        if (source.getType() == type) {
            return source;
        }
        BufferedImage converted = new BufferedImage(source.getWidth(), source.getHeight(), type);
        Graphics2D graphics = converted.createGraphics();
        try {
            graphics.drawImage(source, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        return converted;
    }

    private byte[] encodeWebp(BufferedImage image, int quality) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByMIMEType(CONTENT_TYPE);
        if (!writers.hasNext()) {
            throw new IllegalStateException("No WebP image writer available");
        }
        ImageWriter writer = writers.next();
        try (ByteArrayOutputStream output = new ByteArrayOutputStream();
                ImageOutputStream imageOutput = ImageIO.createImageOutputStream(output)) {
            writer.setOutput(imageOutput);
            WebPWriteParam writeParam = (WebPWriteParam) writer.getDefaultWriteParam();
            writeParam.setCompressionType(CompressionType.Lossy);
            writeParam.setCompressionQuality(quality / 100f);
            writeParam.setUseSharpYUV(true);
            writer.write(null, new IIOImage(image, null, null), writeParam);
            imageOutput.flush();
            return output.toByteArray();
        } finally {
            writer.dispose();
        }
    }
}
