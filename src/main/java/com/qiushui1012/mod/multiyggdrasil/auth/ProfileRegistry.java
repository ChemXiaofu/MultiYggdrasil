package com.qiushui1012.mod.multiyggdrasil.auth;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.mojang.authlib.GameProfile;
import com.qiushui1012.mod.multiyggdrasil.config.ConfigAgent;

//#if MC < 11800
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
//#else
//$$ import com.mojang.logging.LogUtils;
//$$ import org.slf4j.Logger;
//#endif

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 玩家身份登记表。
 *
 * <p>名字规则照搬 MultiLogin 的 nameCorrect 行为：以玩家登录名为基础，若该名字已被其他账户占用，
 * 则在其末尾追加/递增数字直到不冲突（见 {@link #incrementString(String)}）。
 * 游戏内 UUID 按最终名字用原版离线 UUID 公式计算，
 * 即 {@code UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(UTF_8))}。
 *
 * <p>账户与名字的对应关系写入配置文件目录下的 {@code multiyggdrasil-profiles.json}，
 * 保证同一账户再次登录时得到相同的名字和 UUID，改名只在名字已被占用时发生一次。
 */
public final class ProfileRegistry {
    //#if MC < 11800
    private static final Logger LOGGER = LogManager.getLogger();
    //#else
    //$$ private static final Logger LOGGER = LogUtils.getLogger();
    //#endif
    private static final String FILE_NAME = "multiyggdrasil-profiles.json";
    private static final String FILE_PROPERTY = "multiyggdrasil.profileFile";
    private static final Gson GSON = new GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .create();
    private static final Type STORAGE_TYPE = new TypeToken<LinkedHashMap<String, Stored>>() {
    }.getType();

    private static volatile ProfileRegistry instance;

    private final Path file;
    /** 账户键（来源名 + 认证服务器返回的账户 UUID） -> 已分配的身份 */
    private final Map<String, Stored> accounts = new LinkedHashMap<>();
    /** 小写最终名字 -> 账户键，用于不区分大小写的重名检查 */
    private final Map<String, String> names = new LinkedHashMap<>();
    private boolean loaded;

    ProfileRegistry(Path file) {
        this.file = file;
    }

    public static ProfileRegistry instance() {
        ProfileRegistry local = instance;
        if (local == null) {
            synchronized (ProfileRegistry.class) {
                local = instance;
                if (local == null) {
                    local = new ProfileRegistry(resolveFile());
                    instance = local;
                }
            }
        }
        return local;
    }

    static synchronized void resetForTests(Path file) {
        instance = new ProfileRegistry(file);
    }

    private static Path resolveFile() {
        String override = System.getProperty(FILE_PROPERTY);
        if (override != null && !override.isEmpty()) {
            return Paths.get(override);
        }
        try {
            return ConfigAgent.configDir().resolve(FILE_NAME);
        } catch (Throwable t) {
            LOGGER.warn("Cannot locate config directory, profile registry uses ./config/{}", FILE_NAME, t);
            return Paths.get("config", FILE_NAME);
        }
    }

    /**
     * 为通过认证的账户分配游戏内身份。
     *
     * @param sourceName 认证源名称（配置节名）
     * @param authId     认证源返回的账户 UUID
     * @param loginName  玩家登录名
     * @return 携带最终名字和离线 UUID 的新档案对象
     */
    public synchronized GameProfile assign(String sourceName, UUID authId, String loginName) {
        ensureLoaded();
        String key = accountKey(sourceName, authId);
        Stored stored = accounts.get(key);
        if (stored == null) {
            String login = sanitizeName(loginName);
            String finalName = login;
            while (true) {
                String owner = names.get(lower(finalName));
                if (owner == null || owner.equals(key)) {
                    break;
                }
                finalName = incrementString(finalName);
            }
            if (!finalName.equals(login)) {
                LOGGER.warn(
                    "The name {} from {} is occupied, change it to {}.", login, sourceName, finalName
                );
            }
            stored = new Stored(finalName, offlineUuid(finalName).toString());
            accounts.put(key, stored);
            names.put(lower(finalName), key);
            save();
            LOGGER.info(
                "Assigned in-game identity {} ({}) for {} from {}", finalName, stored.uuid, login, sourceName
            );
        }
        return new GameProfile(UUID.fromString(stored.uuid), stored.name);
    }

    /** 该档案是否是由本登记表分配的离线 UUID 身份（用于跳过按 Yggdrasil UUID 查皮肤的网络请求）。 */
    public synchronized boolean isAssigned(GameProfile profile) {
        if (profile == null || profile.getId() == null || profile.getName() == null) {
            return false;
        }
        ensureLoaded();
        String key = names.get(lower(profile.getName()));
        if (key == null) {
            return false;
        }
        Stored stored = accounts.get(key);
        return stored != null && stored.name.equals(profile.getName())
            && profile.getId().toString().equalsIgnoreCase(stored.uuid);
    }

    public Path file() {
        return file;
    }

    private static String accountKey(String sourceName, UUID authId) {
        return sourceName + "|" + authId;
    }

    private static String sanitizeName(String loginName) {
        String name = loginName == null ? "" : loginName.replace(' ', '_');
        return name.isEmpty() ? "1" : name;
    }

    private static String lower(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    static UUID offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 与 MultiLogin {@code AssignInGameFlows#incrementString} 一致的递增规则：
     * 末位不是数字则追加 "1"；末位是 0~8 则加一；末位是 9 则进位（该位归零，递归递增前缀）；
     * 空字符串得到 "1"。
     */
    static String incrementString(String source) {
        if (source.isEmpty()) {
            return "1";
        }
        char last = source.charAt(source.length() - 1);
        if (Character.isDigit(last)) {
            int digit = Character.getNumericValue(last);
            if (digit == 9) {
                return incrementString(source.substring(0, source.length() - 1)) + "0";
            }
            return source.substring(0, source.length() - 1) + (digit + 1);
        }
        return source + "1";
    }

    private void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            String json = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            LinkedHashMap<String, Stored> parsed = GSON.fromJson(json, STORAGE_TYPE);
            if (parsed == null) {
                return;
            }
            for (Map.Entry<String, Stored> entry : parsed.entrySet()) {
                Stored stored = entry.getValue();
                if (stored == null || stored.name == null || stored.uuid == null) {
                    continue;
                }
                stored.name = sanitizeName(stored.name);
                try {
                    UUID.fromString(stored.uuid);
                } catch (IllegalArgumentException e) {
                    LOGGER.warn("Skipping invalid profile entry {} in {}", entry.getKey(), file);
                    continue;
                }
                if (names.containsKey(lower(stored.name))) {
                    LOGGER.warn(
                        "Skipping duplicated profile name {} for {} in {}", stored.name, entry.getKey(), file
                    );
                    continue;
                }
                accounts.put(entry.getKey(), stored);
                names.put(lower(stored.name), entry.getKey());
            }
        } catch (Exception e) {
            LOGGER.error("Cannot read profile registry {}, starting with an empty one.", file, e);
            accounts.clear();
            names.clear();
            try {
                Files.move(
                    file,
                    file.resolveSibling(file.getFileName().toString() + ".corrupt"),
                    StandardCopyOption.REPLACE_EXISTING
                );
            } catch (IOException ignored) {
            }
        }
    }

    private void save() {
        try {
            Path absolute = file.toAbsolutePath();
            Path dir = absolute.getParent();
            if (dir != null) {
                Files.createDirectories(dir);
            }
            Path temp = Files.createTempFile(dir, "multiyggdrasil-profiles", ".tmp");
            try {
                Files.write(temp, GSON.toJson(accounts, STORAGE_TYPE).getBytes(StandardCharsets.UTF_8));
                try {
                    Files.move(temp, absolute, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp, absolute, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException e) {
            LOGGER.error("Cannot save profile registry to {}", file, e);
        }
    }

    private static final class Stored {
        String name;
        String uuid;

        Stored() {
        }

        Stored(String name, String uuid) {
            this.name = name;
            this.uuid = uuid;
        }
    }
}
