package com.qinhu.oasis.common.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qinhu.oasis.common.dto.WeatherVO;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.service.WeatherService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

/**
 * 天气服务实现 - 升级为和风天气 EdDSA JWT 鉴权模式
 *
 * @author AiKiFan
 * @date 2026-05-05
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WeatherServiceImpl implements WeatherService {

    private static final String CACHE_KEY_PREFIX = "weather:now:";
    /** 最近一次成功获取的真实天气，作为外部 API 故障时的长期兜底 */
    private static final String LAST_CACHE_KEY_PREFIX = "weather:last:";
    private static final long CACHE_TTL_MINUTES = 30;
    private static final long LAST_CACHE_TTL_HOURS = 24;

    private static final String SOURCE_LIVE = "live";
    private static final String SOURCE_CACHE_24H = "cache24h";
    private static final String SOURCE_MOCK = "mock";
    private static final int COORDINATE_SCALE = 2;

    /** 复用的 HttpClient 单例，避免每次请求重复创建连接池 */
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .build();

    // ── 从 application.yml 读取新配置 ───────────────────────
    @Value("${third-party.hefeng-weather.base-url}")
    private String baseUrl;

    @Value("${third-party.hefeng-weather.project-id}")
    private String projectId; // 对应截图中的项目 ID: 4C88VDQTG9

    @Value("${third-party.hefeng-weather.key-id}")
    private String keyId; // 对应截图中的凭据 ID: T9PRE4WXUE

    @Value("${third-party.hefeng-weather.private-key}")
    private String privateKeyString;

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final I18nUtil i18nUtil;

    @Override
    public WeatherVO getWeather(double lon, double lat) {
        validateCoordinates(lon, lat);
        double normalizedLon = normalizeCoordinate(lon);
        double normalizedLat = normalizeCoordinate(lat);
        String location = formatLocation(normalizedLon, normalizedLat);
        String cacheKey = CACHE_KEY_PREFIX + location;
        String lastCacheKey = LAST_CACHE_KEY_PREFIX + location;

        // 1. 尝试读取 30 分钟实时缓存
        try {
            String cached = stringRedisTemplate.opsForValue().get(cacheKey);
            if (cached != null) {
                log.debug("[Weather] Redis cache hit: {}", cacheKey);
                return markLive(objectMapper.readValue(cached, WeatherVO.class));
            }
        } catch (Exception e) {
            log.warn("[Weather] Redis read failed: {}", e.getMessage());
        }

        // 2. 缓存未命中时调用外部 API；成功后同时刷新实时缓存和 24 小时真实数据兜底。
        try {
            WeatherVO vo = fetchFromApi(normalizedLon, normalizedLat);
            try {
                String json = objectMapper.writeValueAsString(vo);
                stringRedisTemplate.opsForValue().set(cacheKey, json, CACHE_TTL_MINUTES, TimeUnit.MINUTES);
                stringRedisTemplate.opsForValue().set(lastCacheKey, json, LAST_CACHE_TTL_HOURS, TimeUnit.HOURS);
            } catch (Exception e) {
                log.warn("[Weather] Redis write failed: {}", e.getMessage());
            }
            return vo;
        } catch (Exception e) {
            log.error("[Weather] API error for location={}, attempting 24-hour cached fallback. Error: {}", location, e.getMessage());

            // 3. API 失败时返回最近 24 小时内的真实天气数据，仅标记内存副本，不写回缓存。
            try {
                String lastCached = stringRedisTemplate.opsForValue().get(lastCacheKey);
                if (lastCached != null) {
                    log.warn("[Weather] Returning 24-hour cached fallback: {}", lastCacheKey);
                    return markDegraded(objectMapper.readValue(lastCached, WeatherVO.class), SOURCE_CACHE_24H);
                }
            } catch (Exception cacheException) {
                log.warn("[Weather] Fallback cache read failed: {}", cacheException.getMessage());
            }

            // 4. Redis 同样不可用或没有成功天气快照时，才返回固定 Mock 数据。
            return buildMockWeather();
        }
    }

    /**
     * 校验经纬度是否为有限数并处于合法范围内。
     */
    public static boolean isValidCoordinates(double lon, double lat) {
        return Double.isFinite(lon) && Double.isFinite(lat)
                && lon >= -180 && lon <= 180
                && lat >= -90 && lat <= 90;
    }

    /**
     * 将坐标量化到固定小数位（2 位，约 1km 粒度），同时处理负数和 -0.0。
     */
    public static double normalizeCoordinate(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("坐标必须为有限数");
        }
        double rounded = BigDecimal.valueOf(value)
                .setScale(COORDINATE_SCALE, RoundingMode.HALF_UP)
                .doubleValue();
        return rounded == 0.0 ? 0.0 : rounded;
    }

    /**
     * 生成固定格式的规范化坐标，统一用于外部请求和 Redis key。
     */
    public static String formatLocation(double lon, double lat) {
        return String.format(Locale.ROOT, "%.2f,%.2f",
                normalizeCoordinate(lon), normalizeCoordinate(lat));
    }

    private void validateCoordinates(double lon, double lat) {
        if (!isValidCoordinates(lon, lat)) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg("weather.coordinate.invalid"));
        }
    }

    private WeatherVO markLive(WeatherVO vo) {
        vo.setStale(false);
        vo.setSource(SOURCE_LIVE);
        if (vo.getFetchedAt() == null || vo.getFetchedAt().isBlank()) {
            vo.setFetchedAt(vo.getObsTime() != null && !vo.getObsTime().isBlank()
                    ? vo.getObsTime() : Instant.now().toString());
        }
        return vo;
    }

    private WeatherVO markDegraded(WeatherVO vo, String source) {
        vo.setStale(true);
        vo.setSource(source);
        if (vo.getFetchedAt() == null || vo.getFetchedAt().isBlank()) {
            vo.setFetchedAt(vo.getObsTime() != null && !vo.getObsTime().isBlank()
                    ? vo.getObsTime() : Instant.now().toString());
        }
        return vo;
    }

    /**
     * 核心：生成 EdDSA 算法的 JWT Token (官方标准实现)
     */
    private String generateQWeatherToken() throws Exception {
        // 1. 提取纯净的私钥 Base64 字符串
        String cleanKey = privateKeyString
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");

        byte[] privateKeyBytes = Base64.getDecoder().decode(cleanKey);
        PKCS8EncodedKeySpec keySpec = new PKCS8EncodedKeySpec(privateKeyBytes);
        KeyFactory keyFactory = KeyFactory.getInstance("EdDSA");
        PrivateKey privateKey = keyFactory.generatePrivate(keySpec);

        // 2. 构造 Header (alg=EdDSA, kid=凭据ID)
        String headerJson = "{\"alg\": \"EdDSA\", \"kid\": \"" + keyId + "\"}";

        // 3. 构造 Payload (sub=项目ID, iat=当前时间前30秒)
        long iat = ZonedDateTime.now(ZoneOffset.UTC).toEpochSecond() - 30;
        long exp = iat + 900; // 15分钟有效
        String payloadJson = "{\"sub\": \"" + projectId + "\", \"iat\": " + iat + ", \"exp\": " + exp + "}";

        // 4. Base64URL 编码 (无填充)
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String headerEncoded = encoder.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8));
        String payloadEncoded = encoder.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        String dataToSign = headerEncoded + "." + payloadEncoded;

        // 5. 签名
        Signature signer = Signature.getInstance("EdDSA");
        signer.initSign(privateKey);
        signer.update(dataToSign.getBytes(StandardCharsets.UTF_8));
        byte[] signature = signer.sign();
        String signatureEncoded = encoder.encodeToString(signature);

        return dataToSign + "." + signatureEncoded;
    }

    private WeatherVO fetchFromApi(double lon, double lat) throws Exception {
        String location = formatLocation(lon, lat);
        // 生成 Token
        String token = generateQWeatherToken();

        // 注意：URL 绝对不能再带 &key=
        String nowUrl = baseUrl + "/weather/now?location=" + location;
        String forecastUrl = baseUrl + "/weather/3d?location=" + location;

        // 构建带 Authorization Header 的请求
        HttpRequest nowReq = HttpRequest.newBuilder()
                .uri(URI.create(nowUrl))
                .header("Authorization", "Bearer " + token)
                .timeout(Duration.ofSeconds(10))
                .GET().build();

        HttpRequest forecastReq = HttpRequest.newBuilder()
                .uri(URI.create(forecastUrl))
                .header("Authorization", "Bearer " + token)
                .timeout(Duration.ofSeconds(10))
                .GET().build();

        // 实时与三日预报并发请求，任一失败都由外层统一进入降级流程
        CompletableFuture<HttpResponse<InputStream>> nowFuture = HTTP_CLIENT.sendAsync(
                nowReq, HttpResponse.BodyHandlers.ofInputStream());
        CompletableFuture<HttpResponse<InputStream>> forecastFuture = HTTP_CLIENT.sendAsync(
                forecastReq, HttpResponse.BodyHandlers.ofInputStream());

        try {
            CompletableFuture.allOf(nowFuture, forecastFuture).join();
        } catch (CompletionException e) {
            nowFuture.cancel(true);
            forecastFuture.cancel(true);
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new Exception("和风天气请求失败: " + cause.getMessage(), cause);
        }

        // 获取并解压响应
        String nowBody = decompressGzip(nowFuture.join());
        String forecastBody = decompressGzip(forecastFuture.join());

        log.debug("[Weather] API Success. Now: {}, Forecast: {}", nowBody, forecastBody);
        return parseResponse(nowBody, forecastBody);
    }

    private String decompressGzip(HttpResponse<InputStream> response) throws Exception {
        String contentEncoding = response.headers().firstValue("Content-Encoding").orElse("");
        try (InputStream is = response.body()) {
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new RuntimeException("和风接口 HTTP 错误: " + response.statusCode());
            }
            if ("gzip".equalsIgnoreCase(contentEncoding)) {
                try (GZIPInputStream gis = new GZIPInputStream(is)) {
                    return new String(gis.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private WeatherVO parseResponse(String nowBody, String forecastBody) throws Exception {
        JsonNode nowRoot = objectMapper.readTree(nowBody);
        JsonNode forecastRoot = objectMapper.readTree(forecastBody);

        if (!"200".equals(nowRoot.path("code").asText())) {
            throw new RuntimeException("和风接口错误: " + nowBody);
        }
        if (!"200".equals(forecastRoot.path("code").asText())) {
            throw new RuntimeException("和风预报接口错误: " + forecastBody);
        }

        JsonNode now = nowRoot.path("now");
        List<WeatherVO.DailyForecast> forecastList = new ArrayList<>();

        for (JsonNode day : forecastRoot.path("daily")) {
            forecastList.add(WeatherVO.DailyForecast.builder()
                    .date(day.path("fxDate").asText())
                    .tempMax(day.path("tempMax").asText())
                    .tempMin(day.path("tempMin").asText())
                    .icon(day.path("iconDay").asText())
                    .text(day.path("textDay").asText())
                    .build());
        }

        return WeatherVO.builder()
                .temp(now.path("temp").asText())
                .feelsLike(now.path("feelsLike").asText())
                .icon(now.path("icon").asText())
                .text(now.path("text").asText())
                .windDir(now.path("windDir").asText())
                .windScale(now.path("windScale").asText())
                .humidity(now.path("humidity").asText())
                .obsTime(now.path("obsTime").asText())
                .forecast(forecastList)
                .stale(false)
                .source(SOURCE_LIVE)
                .fetchedAt(Instant.now().toString())
                .build();
    }

    private WeatherVO buildMockWeather() {
        log.info("[Weather] Returning fallback mock data");
        List<WeatherVO.DailyForecast> mockForecast = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            mockForecast.add(WeatherVO.DailyForecast.builder()
                    .date(LocalDate.now().plusDays(i).toString())
                    .tempMax("28").tempMin("18").icon("100").text("晴")
                    .build());
        }
        return WeatherVO.builder()
                .temp("24").feelsLike("23").icon("100").text("晴")
                .windDir("南风").windScale("3").humidity("50")
                .obsTime(java.time.LocalDateTime.now().toString())
                .forecast(mockForecast)
                .stale(true)
                .source(SOURCE_MOCK)
                .fetchedAt(Instant.now().toString())
                .build();
    }
}