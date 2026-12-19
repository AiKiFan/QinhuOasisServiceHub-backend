package com.qinhu.oasis.common.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Minio 文件存储服务
 * <p>负责校验文件大小与类型、压缩超大图片、生成存储路径并上传到指定 Bucket，返回可访问 URL</p>
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Service
@Slf4j
public class FileStorageService {
    private static final Set<String> ALLOWED_IMAGE_TYPES = Set.of(
            "image/jpeg", "image/png", "image/webp", "image/gif"
    );

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final MinioClient minioClient;
    private final I18nUtil i18nUtil;
    private final ImageCompressor imageCompressor;
    private final long maxImageBytes;

    @Autowired
    public FileStorageService(
            MinioClient minioClient,
            I18nUtil i18nUtil,
            @Value("${app.upload.max-image-bytes:5242880}") long maxImageBytes) {
        this(minioClient, i18nUtil, new ImageCompressor(), maxImageBytes);
    }

    /** 便于单元测试替换压缩器的构造入口 */
    FileStorageService(MinioClient minioClient, I18nUtil i18nUtil, ImageCompressor imageCompressor,
                       long maxImageBytes) {
        this.minioClient = minioClient;
        this.i18nUtil = i18nUtil;
        this.imageCompressor = imageCompressor;
        this.maxImageBytes = maxImageBytes;
    }

    /** 实际上传结果（含压缩后的真实大小） */
    public record StoredImage(String url, long size) {
    }

    /**
     * 上传图片文件到指定 Bucket
     *
     * @param file   上传的文件（仅允许 JPEG/PNG/WebP/GIF，单文件最大 {@code app.upload.max-image-bytes}）
     * @param bucket Minio Bucket 名称
     * @return 文件的相对访问路径及压缩后的字节数
     */
    public StoredImage uploadImage(MultipartFile file, String bucket) {
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BizException(ResultCode.FILE_UPLOAD_FAIL, i18nUtil.msg(ResultCode.FILE_UPLOAD_FAIL));
        }
        if (bytes.length == 0) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
        }
        if (bytes.length > maxImageBytes) {
            throw new BizException(ResultCode.FILE_TOO_LARGE, i18nUtil.msg(ResultCode.FILE_TOO_LARGE));
        }

        String contentType = file.getContentType();
        if (contentType == null || !ALLOWED_IMAGE_TYPES.contains(contentType.toLowerCase(Locale.ROOT))) {
            throw new BizException(ResultCode.FILE_TYPE_NOT_ALLOWED,
                    i18nUtil.msg(ResultCode.FILE_TYPE_NOT_ALLOWED));
        }

        ImageCompressor.ProcessedImage processed = imageCompressor.process(bytes, contentType,
                file.getOriginalFilename(), i18nUtil);
        String objectName = LocalDate.now().format(DATE_FORMATTER)
                + "/" + UUID.randomUUID().toString().replace("-", "") + "." + processed.extension();

        putObject(bucket, objectName, processed.bytes(), processed.contentType());

        // 只返回相对路径，不拼 minio.endpoint。
        // 拼上 endpoint 会把主机地址固化进数据库，部署环境一变（换 IP 或上域名）
        // 历史图片全部失效；相对路径交由前端按当前可访问地址拼接，与部署环境解耦。
        return new StoredImage("/" + bucket + "/" + objectName, processed.bytes().length);
    }

    /** 写入 MinIO（包级可见，便于单元测试捕获压缩后的字节流） */
    void putObject(String bucket, String objectName, byte[] bytes, String contentType) {
        try {
            minioClient.putObject(
                    PutObjectArgs.builder()
                            .bucket(bucket)
                            .object(objectName)
                            .stream(new ByteArrayInputStream(bytes), bytes.length, -1)
                            .contentType(contentType)
                            .build()
            );
        } catch (Exception e) {
            log.error("Minio upload failed: bucket={}, object={}", bucket, objectName, e);
            throw new BizException(ResultCode.FILE_UPLOAD_FAIL, i18nUtil.msg(ResultCode.FILE_UPLOAD_FAIL));
        }
    }
}
