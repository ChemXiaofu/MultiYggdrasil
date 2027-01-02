package com.qiushui1012.mod.multiyggdrasil.auth;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
 *
 * <p>若需要把某些玩家的身份改回旧 UUID（例如启用 MultiLogin 之前就进过服、旧数据不是按离线 UUID 保存的玩家），
 * 可在同目录下的 {@code multiyggdrasil-uuid-remap.json} 中手动指定重映射规则。
 * 重映射一经应用会写回登记表，此后即使删除规则也不会回退。
 */
public final class ProfileRegistry {
    //#if MC < 11800
    private static final Logger LOGGER = LogManager.getLogger();
    //#else
    //$$ private static final Logger LOGGER = LogUtils.getLogger();
    //#endif
    private static final String FILE_NAME = "multiyggdrasil-profiles.json";
    private static final String FILE_PROPERTY = "multiyggdrasil.profileFile";
    private static final String REMAP_FILE_NAME = "multiyggdrasil-uuid-remap.json";
    private static final String REMAP_FILE_PROPERTY = "multiyggdrasil.remapFile";
    private static final Gson GSON = new GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .create();
    private static final Type STORAGE_TYPE = new TypeToken<LinkedHashMap<String, Stored>>() {
    }.getType();
    private static final Type REMAP_TYPE = new TypeToken<LinkedHashMap<String, String>>() {
    }.getType();

    private static volatile ProfileRegistry instance;

    private final Path file;
    private final Path remapFile;
    /** 账户键（来源名 + 认证服务器返回的账户 UUID） -> 已分配的身份 */
    private final Map<String, Stored> accounts = new LinkedHashMap<>();
    /** 小写最终名字 -> 账户键，用于不区分大小写的重名检查 */
    private final Map<String, String> names = new LinkedHashMap<>();
    /** 小写 UUID -> 账户键，用于重映射时避免两个账户共用一个 UUID */
    private final Map<String, String> uuids = new LinkedHashMap<>();
    /** 小写规则键 -> 目标 UUID（规则键可以是最终名字、登录名、当前 UUID 或 来源|认证账户UUID） */
    private final Map<String, UUID> remaps = new LinkedHashMap<>();
    private boolean remapsLoaded;
    private String remapSnapshot;
    private boolean loaded;

    ProfileRegistry(Path file) {
        this.file = file;
        this.remapFile = resolveRemapFile(file);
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

    private static Path resolveRemapFile(Path profileFile) {
        String override = System.getProperty(REMAP_FILE_PROPERTY);
        if (override != null && !override.isEmpty()) {
            return Paths.get(override);
        }
        Path parent = profileFile.toAbsolutePath().getParent();
        return parent == null ? Paths.get(REMAP_FILE_NAME) : parent.resolve(REMAP_FILE_NAME);
    }

    /**
     * 为通过认证的账户分配游戏内身份。
     *
     * <p>若存在 UUID 重映射规则（按最终名字、登录名、默认离线 UUID 或账户键匹配），
     * 新账户直接采用规则指定的 UUID；已有账户在规则文件变化后的下一次登录时同步更新。
     *
     * @param sourceName 认证源名称（配置节名）
     * @param authId     认证源返回的账户 UUID
     * @param loginName  玩家登录名
     * @return 携带最终名字和目标 UUID 的档案对象
     */
    public synchronized GameProfile assign(String sourceName, UUID authId, String loginName) {
        ensureLoaded();
        reloadRemapsIfChanged();
        String key = accountKey(sourceName, authId);
        Stored stored = accounts.get(key);
        if (stored != null) {
            // 旧版登记表没有记录原始登录名，补写后重名被改名的账户也能按登录名找回来源。
            String login = sanitizeName(loginName);
            if (!login.equals(stored.login)) {
                stored.login = login;
                save();
            }
        }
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
            UUID offline = offlineUuid(finalName);
            UUID uuid = remapFor(key, finalName, login, offline.toString());
            if (uuid == null) {
                uuid = offline;
            } else {
                String owner = uuids.get(lower(uuid.toString()));
                if (owner != null && !owner.equals(key)) {
                    LOGGER.warn(
                        "Cannot remap UUID of {} to {}: already used by {}; keeping offline UUID {}.",
                        finalName, uuid, owner, offline
                    );
                    uuid = offline;
                } else if (!uuid.equals(offline)) {
                    LOGGER.info(
                        "Using remapped UUID {} for {} (offline UUID would be {}).", uuid, finalName, offline
                    );
                }
            }
            stored = new Stored(finalName, uuid.toString(), login);
            accounts.put(key, stored);
            names.put(lower(finalName), key);
            uuids.put(lower(stored.uuid), key);
            save();
            LOGGER.info(
                "Assigned in-game identity {} ({}) for {} from {}", finalName, stored.uuid, login, sourceName
            );
        }
        return new GameProfile(UUID.fromString(stored.uuid), stored.name);
    }

    /**
     * 按登录名返回该玩家此前认证成功过的认证源名称（按登记表顺序去重），
     * 供登录校验优先请求已知来源，避免每次都从第一个源开始轮询。
     *
     * <p>匹配最终名字或原始登录名，均不区分大小写；重名被追加后缀的账户用原始登录名也能找到。
     * 同一登录名在不同来源出现过时会返回多个来源，由调用方按顺序依次尝试。
     */
    public synchronized List<String> cachedSources(String loginName) {
        if (loginName == null || loginName.isEmpty()) {
            return Collections.emptyList();
        }
        ensureLoaded();
        String login = lower(sanitizeName(loginName));
        Set<String> result = new LinkedHashSet<>();
        for (Map.Entry<String, Stored> entry : accounts.entrySet()) {
            Stored stored = entry.getValue();
            String storedLogin = stored.login == null ? stored.name : stored.login;
            if (login.equals(lower(stored.name)) || login.equals(lower(storedLogin))) {
                int split = entry.getKey().lastIndexOf('|');
                if (split > 0) {
                    result.add(entry.getKey().substring(0, split));
                }
            }
        }
        return new ArrayList<>(result);
    }

    /** 该档案是否是由本登记表分配的身份（用于跳过按 Yggdrasil UUID 查皮肤的网络请求）。 */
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

    public Path remapFile() {
        return remapFile;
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

    /**
     * 查找适用于该账户的 UUID 重映射目标。匹配顺序：
     * 最终名字（不区分大小写）→ 登录名（仅新账户，不区分大小写）→ 当前/默认 UUID → 账户键（{@code 来源|认证UUID}）。
     * 规则键均不区分大小写。
     */
    private UUID remapFor(String key, String finalName, String loginName, String currentUuid) {
        UUID target = null;
        if (finalName != null) {
            target = remaps.get(lower(finalName));
        }
        if (target == null && loginName != null) {
            target = remaps.get(lower(loginName));
        }
        if (target == null && currentUuid != null) {
            target = remaps.get(lower(currentUuid));
        }
        if (target == null) {
            target = remaps.get(lower(key));
        }
        return target;
    }

    private void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        if (Files.isRegularFile(file)) {
            try {
                String json = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                LinkedHashMap<String, Stored> parsed = GSON.fromJson(json, STORAGE_TYPE);
                if (parsed != null) {
                    for (Map.Entry<String, Stored> entry : parsed.entrySet()) {
                        Stored stored = entry.getValue();
                        if (stored == null || stored.name == null || stored.uuid == null) {
                            continue;
                        }
                        stored.name = sanitizeName(stored.name);
                        stored.login = stored.login == null ? stored.name : sanitizeName(stored.login);
                        try {
                            stored.uuid = UUID.fromString(stored.uuid).toString();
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
                        if (uuids.containsKey(lower(stored.uuid))) {
                            LOGGER.warn(
                                "Profile {} ({}) shares UUID {} with {} in {}",
                                stored.name, entry.getKey(), stored.uuid, uuids.get(lower(stored.uuid)), file
                            );
                        }
                        accounts.put(entry.getKey(), stored);
                        names.put(lower(stored.name), entry.getKey());
                        uuids.putIfAbsent(lower(stored.uuid), entry.getKey());
                    }
                }
            } catch (Exception e) {
                LOGGER.error("Cannot read profile registry {}, starting with an empty one.", file, e);
                accounts.clear();
                names.clear();
                uuids.clear();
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
        // 登记表载入后再应用重映射规则，使已有玩家也能被手动改回旧 UUID。
        reloadRemapsIfChanged();
    }

    /**
     * 重新读取重映射规则文件（若内容有变化），并把新规则应用到已登记的账户。
     * 每次有玩家登录时调用，因此改完规则无需重启服务端，玩家下次登录即生效。
     */
    private void reloadRemapsIfChanged() {
        String content = null;
        if (Files.isRegularFile(remapFile)) {
            try {
                content = new String(Files.readAllBytes(remapFile), StandardCharsets.UTF_8);
            } catch (IOException e) {
                LOGGER.warn("Cannot read UUID remap file {}, keeping previous rules.", remapFile, e);
                return;
            }
        }
        if (remapsLoaded && Objects.equals(content, remapSnapshot)) {
            return;
        }
        remapsLoaded = true;
        remapSnapshot = content;
        Map<String, UUID> parsed = parseRemaps(content);
        if (parsed == null) {
            // 解析失败（例如文件正编辑到一半）时保留上一次生效的规则。
            return;
        }
        remaps.clear();
        remaps.putAll(parsed);
        if (!remaps.isEmpty()) {
            LOGGER.info("Loaded {} UUID remap rule(s) from {}.", remaps.size(), remapFile);
        }
        applyRemaps();
    }

    private Map<String, UUID> parseRemaps(String content) {
        if (content == null) {
            return new LinkedHashMap<>();
        }
        try {
            LinkedHashMap<String, String> raw = GSON.fromJson(content, REMAP_TYPE);
            Map<String, UUID> result = new LinkedHashMap<>();
            if (raw == null) {
                return result;
            }
            for (Map.Entry<String, String> entry : raw.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();
                if (key == null || key.trim().isEmpty()) {
                    continue;
                }
                if (value == null) {
                    LOGGER.warn("Ignoring UUID remap rule '{}' without a target UUID in {}.", key, remapFile);
                    continue;
                }
                try {
                    result.put(lower(key.trim()), UUID.fromString(value.trim()));
                } catch (IllegalArgumentException e) {
                    LOGGER.warn("Ignoring UUID remap rule '{}' with invalid UUID '{}' in {}.", key, value, remapFile);
                }
            }
            return result;
        } catch (JsonParseException e) {
            LOGGER.warn("Cannot parse UUID remap file {}, keeping previous rules.", remapFile, e);
            return null;
        }
    }

    private void applyRemaps() {
        if (remaps.isEmpty()) {
            return;
        }
        boolean changed = false;
        for (Map.Entry<String, Stored> entry : accounts.entrySet()) {
            String key = entry.getKey();
            Stored stored = entry.getValue();
            UUID target = remapFor(key, stored.name, null, stored.uuid);
            if (target == null || target.toString().equalsIgnoreCase(stored.uuid)) {
                continue;
            }
            String owner = uuids.get(lower(target.toString()));
            if (owner != null && !owner.equals(key)) {
                LOGGER.warn(
                    "Cannot remap UUID of {} ({}) to {}: already used by {}.",
                    stored.name, stored.uuid, target, owner
                );
                continue;
            }
            LOGGER.info("Remapped UUID of {} from {} to {}.", stored.name, stored.uuid, target);
            String oldKey = lower(stored.uuid);
            if (key.equals(uuids.get(oldKey))) {
                uuids.remove(oldKey);
            }
            stored.uuid = target.toString();
            uuids.put(lower(stored.uuid), key);
            changed = true;
        }
        if (changed) {
            save();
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
        /** 原始登录名（重名被追加后缀时与最终名字不同），旧版登记表载入时回退为最终名字 */
        String login;

        Stored() {
        }

        Stored(String name, String uuid, String login) {
            this.name = name;
            this.uuid = uuid;
            this.login = login;
        }
    }
}
