package com.qinhu.oasis.common.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import org.springframework.stereotype.Component;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * 服务端图片校验与兜底压缩
 *
 * <p>前端已做一轮压缩；这里作为服务端防线：</p>
 * <ul>
 *   <li>校验文件魔数与可解码性，拒绝伪造 Content-Type 的上传</li>
 *   <li>对最长边超过 {@value #MAX_EDGE}px 或体积超过 {@value #RECOMPRESS_THRESHOLD_BYTES} 的
 *       JPEG / PNG 重新缩放编码，控制 MinIO 存储体积与公网读取带宽</li>
 *   <li>GIF 与 WebP 不经过 ImageIO 重编码，避免丢失动画或引入额外解码依赖，仅做魔数与大小校验</li>
 * </ul>
 */
@Component
public class ImageCompressor {

    static final int MAX_EDGE = 1920;
    static final long RECOMPRESS_THRESHOLD_BYTES = 1_000_000L;
    private static final float JPEG_QUALITY = 0.82f;

    public record ProcessedImage(byte[] bytes, String extension, String contentType) {
    }

    public ProcessedImage process(byte[] bytes, String declaredContentType, String filename,
                                  I18nUtil i18nUtil) {
        String mime = declaredContentType.toLowerCase(Locale.ROOT);
        return switch (mime) {
            case "image/gif" -> {
                if (!hasGifHeader(bytes)) {
                    throw invalidType(i18nUtil);
                }
                yield new ProcessedImage(bytes, "gif", "image/gif");
            }
            case "image/webp" -> {
                if (!hasWebpHeader(bytes)) {
                    throw invalidType(i18nUtil);
                }
                yield new ProcessedImage(bytes, "webp", "image/webp");
            }
            case "image/jpeg", "image/png" -> compressRaster(bytes, mime, i18nUtil);
            default -> throw invalidType(i18nUtil);
        };
    }

    private ProcessedImage compressRaster(byte[] bytes, String mime, I18nUtil i18nUtil) {
        BufferedImage source;
        try {
            source = ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            throw invalidType(i18nUtil);
        }
        if (source == null) {
            throw invalidType(i18nUtil);
        }

        int width = source.getWidth();
        int height = source.getHeight();
        if (Math.max(width, height) <= MAX_EDGE && bytes.length <= RECOMPRESS_THRESHOLD_BYTES) {
            String ext = "image/png".equals(mime) ? "png" : "jpg";
            return new ProcessedImage(bytes, ext, mime);
        }

        double scale = Math.min(1.0d, (double) MAX_EDGE / Math.max(width, height));
        int targetWidth = Math.max(1, (int) Math.round(width * scale));
        int targetHeight = Math.max(1, (int) Math.round(height * scale));
        boolean hasAlpha = source.getColorModel().hasAlpha();

        BufferedImage scaled = new BufferedImage(
                targetWidth, targetHeight, hasAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = scaled.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (!hasAlpha) {
                graphics.setColor(java.awt.Color.WHITE);
                graphics.fillRect(0, 0, targetWidth, targetHeight);
            }
            graphics.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        } finally {
            graphics.dispose();
        }

        try {
            if (hasAlpha) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ImageIO.write(scaled, "png", out);
                return new ProcessedImage(out.toByteArray(), "png", "image/png");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            var writer = ImageIO.getImageWritersByFormatName("JPEG").next();
            try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
                writer.setOutput(ios);
                ImageWriteParam param = writer.getDefaultWriteParam();
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(JPEG_QUALITY);
                writer.write(null, new IIOImage(scaled, null, null), param);
            } finally {
                writer.dispose();
            }
            return new ProcessedImage(out.toByteArray(), "jpg", "image/jpeg");
        } catch (IOException e) {
            throw new BizException(ResultCode.FILE_UPLOAD_FAIL, i18nUtil.msg(ResultCode.FILE_UPLOAD_FAIL));
        }
    }

    private boolean hasGifHeader(byte[] bytes) {
        if (bytes.length < 6) {
            return false;
        }
        String header = new String(bytes, 0, 6, java.nio.charset.StandardCharsets.US_ASCII);
        return "GIF87a".equals(header) || "GIF89a".equals(header);
    }

    private boolean hasWebpHeader(byte[] bytes) {
        if (bytes.length < 12) {
            return false;
        }
        String riff = new String(bytes, 0, 4, java.nio.charset.StandardCharsets.US_ASCII);
        String webp = new String(bytes, 8, 4, java.nio.charset.StandardCharsets.US_ASCII);
        return "RIFF".equals(riff) && "WEBP".equals(webp);
    }

    private BizException invalidType(I18nUtil i18nUtil) {
        return new BizException(ResultCode.FILE_TYPE_NOT_ALLOWED, i18nUtil.msg(ResultCode.FILE_TYPE_NOT_ALLOWED));
    }
}
