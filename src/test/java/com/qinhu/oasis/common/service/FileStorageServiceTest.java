package com.qinhu.oasis.common.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.i18n.LocaleContextHolder;
import com.qinhu.oasis.common.result.ResultCode;
import io.minio.MinioClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/**
 * 文件存储与图片压缩单元测试
 */
@DisplayName("FileStorageService 图片上传、压缩与大小限制")
class FileStorageServiceTest {

    private static final long MAX_BYTES = 5L * 1024 * 1024;

    @AfterEach
    void tearDown() {
        LocaleContextHolder.clear();
    }

    private FileStorageService newService(MinioClient minioClient) {
        ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("i18n/messages");
        messageSource.setDefaultEncoding("UTF-8");
        return new FileStorageService(minioClient, new I18nUtil(messageSource), MAX_BYTES);
    }

    private byte[] noisyJpeg(int width, int height, float quality) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        java.util.Random random = new java.util.Random(42);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                // 模拟真实风景照的渐变与轻纹理，避免纯随机噪点导致 JPEG 无法有效压缩
                int r = (int) (128 + 100 * Math.sin(x / 90.0) + random.nextInt(24));
                int g = (int) (140 + 90 * Math.sin(y / 110.0) + random.nextInt(24));
                int b = (int) (120 + 110 * Math.cos((x + y) / 150.0) + random.nextInt(24));
                image.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        var writer = ImageIO.getImageWritersByFormatName("JPEG").next();
        try (var ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            var param = writer.getDefaultWriteParam();
            param.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.write(null, new javax.imageio.IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    @Test
    @DisplayName("高分辨率大图上传：自动缩放到 1920px 内并重新编码为 JPEG，体积显著下降")
    void compressesLargeJpegBeforeStoring() throws Exception {
        MinioClient minioClient = mock(MinioClient.class);
        FileStorageService service = spy(newService(minioClient));
        doNothing().when(service).putObject(anyString(), anyString(), any(), anyString());

        byte[] raw = noisyJpeg(3200, 2400, 0.95f);
        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", raw);

        FileStorageService.StoredImage stored = service.uploadImage(file, "qosh-ugc-images");

        ArgumentCaptor<byte[]> bytesCaptor = ArgumentCaptor.forClass(byte[].class);
        ArgumentCaptor<String> contentTypeCaptor = ArgumentCaptor.forClass(String.class);
        verify(service).putObject(anyString(), anyString(), bytesCaptor.capture(), contentTypeCaptor.capture());
        byte[] storedBytes = bytesCaptor.getValue();

        assertThat(contentTypeCaptor.getValue()).isEqualTo("image/jpeg");
        assertThat(storedBytes.length).isLessThan(raw.length / 2);
        assertThat(stored.size()).isEqualTo(storedBytes.length);
        assertThat(stored.url()).startsWith("/qosh-ugc-images/").endsWith(".jpg");

        BufferedImage decoded = ImageIO.read(new java.io.ByteArrayInputStream(storedBytes));
        assertThat(Math.max(decoded.getWidth(), decoded.getHeight())).isLessThanOrEqualTo(1920);
        assertThat((double) decoded.getWidth() / decoded.getHeight()).isCloseTo(4.0 / 3.0, within(0.02));
    }

    @Test
    @DisplayName("已压缩的小图：不重复编码，保留原始字节")
    void keepsSmallImageUntouched() throws Exception {
        MinioClient minioClient = mock(MinioClient.class);
        FileStorageService service = spy(newService(minioClient));
        doNothing().when(service).putObject(anyString(), anyString(), any(), anyString());

        byte[] raw = noisyJpeg(800, 600, 0.75f);
        assertThat(raw.length).isLessThan(1_000_000);
        MockMultipartFile file = new MockMultipartFile("file", "small.jpg", "image/jpeg", raw);

        FileStorageService.StoredImage stored = service.uploadImage(file, "qosh-ugc-images");

        assertThat(stored.size()).isEqualTo(raw.length);
    }

    @Test
    @DisplayName("超过 5MB 硬上限：直接拒绝且不写入 MinIO")
    void rejectsOversizedFile() throws Exception {
        MinioClient minioClient = mock(MinioClient.class);
        LocaleContextHolder.set(Locale.US);
        FileStorageService service = newService(minioClient);
        byte[] oversized = new byte[(int) MAX_BYTES + 1];
        MockMultipartFile file = new MockMultipartFile("file", "big.jpg", "image/jpeg", oversized);

        assertThatThrownBy(() -> service.uploadImage(file, "qosh-ugc-images"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.FILE_TOO_LARGE);

        verify(minioClient, never()).putObject(any());
    }

    @Test
    @DisplayName("伪造图片 Content-Type 的非图片字节：拒绝上传")
    void rejectsSpoofedImageContent() {
        MinioClient minioClient = mock(MinioClient.class);
        FileStorageService service = newService(minioClient);
        MockMultipartFile fake = new MockMultipartFile(
                "file", "evil.jpg", "image/jpeg", "not an image at all".getBytes());

        assertThatThrownBy(() -> service.uploadImage(fake, "qosh-ugc-images"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.FILE_TYPE_NOT_ALLOWED);
    }

    private static org.assertj.core.data.Percentage within(double value) {
        return org.assertj.core.data.Percentage.withPercentage(value * 100);
    }
}
