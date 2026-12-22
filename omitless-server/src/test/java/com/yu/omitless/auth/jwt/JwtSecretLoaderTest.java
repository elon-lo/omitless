package com.yu.omitless.auth.jwt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 JWT 密钥优先取配置值, 未配置时读取或生成密钥文件
 *
 * @author elonlo
 * @since 0.1.0
 */
class JwtSecretLoaderTest {

    private static final String CONFIGURED = "configured_secret_with_at_least_32_bytes";

    @TempDir
    Path dir;

    @Test
    void configuredSecretWinsAndNoFileIsWritten() {
        Path file = dir.resolve("jwt-secret");

        assertEquals(CONFIGURED, JwtSecretLoader.load(CONFIGURED, file));
        assertFalse(Files.exists(file));
    }

    @Test
    void blankSecretGeneratesARandomKeyOnceAndReusesIt() throws Exception {
        Path file = dir.resolve("data").resolve("jwt-secret");

        String first = JwtSecretLoader.load("", file);
        String second = JwtSecretLoader.load(null, file);

        assertTrue(first.length() >= 32);
        assertEquals(first, Files.readString(file, StandardCharsets.UTF_8));
        assertEquals(first, second);
        assertNotEquals(first, JwtSecretLoader.load(" ", dir.resolve("other-instance")));
    }

    @Test
    void existingFileIsReadWithoutTrailingNewline() throws Exception {
        Path file = dir.resolve("jwt-secret");
        Files.writeString(file, CONFIGURED + "\n", StandardCharsets.UTF_8);

        assertEquals(CONFIGURED, JwtSecretLoader.load(null, file));
    }

    @Test
    void secretsShorterThan32BytesAreRejected() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> JwtSecretLoader.load("too-short", dir.resolve("unused")));

        Path file = dir.resolve("jwt-secret");
        Files.writeString(file, "too-short", StandardCharsets.UTF_8);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> JwtSecretLoader.load("", file));
        assertFalse(error.getMessage().contains("too-short"));
    }
}
