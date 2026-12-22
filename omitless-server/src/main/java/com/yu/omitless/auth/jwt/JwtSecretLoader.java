package com.yu.omitless.auth.jwt;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * JWT 签名密钥加载器
 *
 * @author elonlo
 * @since 0.1.0
 */
public final class JwtSecretLoader {

    private static final Logger log = LoggerFactory.getLogger(JwtSecretLoader.class);

    /**
     * HS256 要求密钥至少 256 位, 按 UTF-8 编码后不少于 32 字节
     */
    private static final int MIN_LENGTH = 32;

    /**
     * 自动生成的随机字节数, Base64 URL 编码后为 43 个字符
     */
    private static final int GENERATED_BYTES = 32;

    private JwtSecretLoader() {
    }

    /**
     * 返回配置的密钥, 或文件中保存的密钥, 两者都没有时生成新密钥并保存到文件
     */
    public static String load(String configured, Path file) {
        if (configured != null && !configured.isBlank()) {
            return requireLength(configured, "OMITLESS_JWT_SECRET");
        }
        try {
            if (Files.exists(file)) {
                return requireLength(Files.readString(file, StandardCharsets.UTF_8).trim(), file.toString());
            }
            return generate(file);
        } catch (IOException error) {
            throw new UncheckedIOException("读写 JWT 密钥文件失败 " + file, error);
        }
    }

    /**
     * 生成随机密钥并写入新文件, 文件已存在时改读已有内容
     */
    private static String generate(Path file) throws IOException {
        byte[] bytes = new byte[GENERATED_BYTES];
        new SecureRandom().nextBytes(bytes);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try {
            Files.writeString(file, secret, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        } catch (FileAlreadyExistsException error) {
            return requireLength(Files.readString(file, StandardCharsets.UTF_8).trim(), file.toString());
        }
        restrictToOwner(file);
        log.info("未配置 JWT 密钥, 已生成随机密钥并保存到 {}", file.toAbsolutePath());
        return secret;
    }

    /**
     * 文件系统支持 POSIX 权限时只允许所有者读写, Windows 上跳过
     */
    private static void restrictToOwner(Path file) throws IOException {
        if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        }
    }

    /**
     * 拒绝过短的密钥, 提示中只给出来源, 不输出密钥本身
     */
    private static String requireLength(String secret, String source) {
        if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_LENGTH) {
            throw new IllegalArgumentException("JWT 密钥至少需要 " + MIN_LENGTH + " 个字节, 来源: " + source);
        }
        return secret;
    }
}
