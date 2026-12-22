package com.qinhu.oasis.common.i18n;

import com.qinhu.oasis.common.result.ResultCode;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 三份 i18n 文案包完整性校验：任何 ResultCode 的 messageKey 都必须在默认、简中、英文三份包中存在，
 * 且三份包的键集合保持一致，避免 Accept-Language 回退到默认包时直接显示 key。
 */
class I18nBundleTest {

    private static final String[] BUNDLES = {
            "i18n/messages.properties",
            "i18n/messages_zh_CN.properties",
            "i18n/messages_en_US.properties"
    };

    private static Properties load(String path) {
        Properties props = new Properties();
        try (InputStreamReader reader = new InputStreamReader(
                new ClassPathResource(path).getInputStream(), StandardCharsets.UTF_8)) {
            props.load(reader);
        } catch (IOException e) {
            throw new IllegalStateException("无法读取文案包: " + path, e);
        }
        return props;
    }

    @Test void allResultCodeKeysExistInEveryBundle() {
        for (String path : BUNDLES) {
            Properties props = load(path);
            for (ResultCode code : ResultCode.values()) {
                String key = code.getMessageKey();
                assertThat(props.getProperty(key))
                        .as("%s 缺少 ResultCode.%s 的文案键 %s", path, code.name(), key)
                        .isNotBlank();
            }
        }
    }

    @Test void allBundlesShareSameKeySet() {
        Map<String, Properties> loaded = new LinkedHashMap<>();
        for (String path : BUNDLES) {
            loaded.put(path, load(path));
        }
        TreeSet<String> base = new TreeSet<>(loaded.get(BUNDLES[0]).stringPropertyNames());
        assertThat(base).isNotEmpty();
        for (String path : BUNDLES) {
            TreeSet<String> keys = new TreeSet<>(loaded.get(path).stringPropertyNames());
            assertThat(keys).as("%s 的文案键集合应与默认包一致", path).containsExactlyElementsOf(base);
        }
    }
}