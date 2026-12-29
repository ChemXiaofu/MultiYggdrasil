package com.qiushui1012.mod.multiyggdrasil.auth;

import com.mojang.authlib.GameProfile;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class ProfileRegistryTest {
    private static final UUID AUTH_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID AUTH_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID AUTH_C = UUID.fromString("00000000-0000-0000-0000-00000000000c");

    @Test
    public void incrementFollowsMultiLoginRule() {
        assertEquals("1", ProfileRegistry.incrementString(""));
        assertEquals("Steve1", ProfileRegistry.incrementString("Steve"));
        assertEquals("Steve2", ProfileRegistry.incrementString("Steve1"));
        assertEquals("Steve9", ProfileRegistry.incrementString("Steve8"));
        assertEquals("Steve10", ProfileRegistry.incrementString("Steve9"));
        assertEquals("Steve100", ProfileRegistry.incrementString("Steve99"));
        assertEquals("Steve101", ProfileRegistry.incrementString("Steve100"));
        assertEquals("a10", ProfileRegistry.incrementString("a9"));
    }

    @Test
    public void assignsOfflineUuidFromFinalName() throws IOException {
        ProfileRegistry registry = registry();
        GameProfile first = registry.assign("Official", AUTH_A, "Steve");
        assertEquals("Steve", first.getName());
        assertEquals(offlineUuid("Steve"), first.getId());

        // 同一账户再次登录保持原身份
        GameProfile again = registry.assign("Official", AUTH_A, "Steve");
        assertEquals(first, again);
        // 同一认证 UUID 换个来源是另一个账户
        GameProfile otherSource = registry.assign("LittleSkin", AUTH_A, "Steve");
        assertEquals("Steve1", otherSource.getName());
        assertEquals(offlineUuid("Steve1"), otherSource.getId());
    }

    @Test
    public void renamesCaseInsensitiveCollisionAndPersists() throws IOException {
        Path file = tempFile();
        ProfileRegistry registry = new ProfileRegistry(file);
        GameProfile first = registry.assign("Official", AUTH_A, "Steve");
        assertEquals("Steve", first.getName());
        // 大小写不同也算重名
        GameProfile second = registry.assign("LittleSkin", AUTH_B, "steve");
        assertEquals("steve1", second.getName());
        assertEquals(offlineUuid("steve1"), second.getId());
        // 名字带数字时按 MultiLogin 的进位规则递增
        GameProfile third = registry.assign("LittleSkin", AUTH_C, "Steve");
        assertEquals("Steve2", third.getName());
        assertEquals(offlineUuid("Steve2"), third.getId());

        // 重新加载文件后身份不变
        ProfileRegistry reloaded = new ProfileRegistry(file);
        assertEquals(first, reloaded.assign("Official", AUTH_A, "Steve"));
        assertEquals(second, reloaded.assign("LittleSkin", AUTH_B, "steve"));
        assertEquals(third, reloaded.assign("LittleSkin", AUTH_C, "Steve"));
        // 新账户仍能看到已占用的名字
        UUID authD = UUID.randomUUID();
        GameProfile fourth = reloaded.assign("Official", authD, "Steve");
        assertEquals("Steve3", fourth.getName());
        assertEquals(offlineUuid("Steve3"), fourth.getId());
        // 已分配的档案能被识别，其它档案不会误判
        assertTrue(reloaded.isAssigned(first));
        assertFalse(reloaded.isAssigned(new GameProfile(AUTH_A, "Steve")));
        assertFalse(reloaded.isAssigned(new GameProfile(offlineUuid("Steve"), "Steve1")));
    }

    @Test
    public void handlesEmptyAndSpacedNames() throws IOException {
        ProfileRegistry registry = registry();
        assertEquals("1", registry.assign("Official", AUTH_A, "").getName());
        assertEquals("offline uuid of 1", offlineUuid("1"), registry.assign("Official", AUTH_A, "").getId());
        GameProfile spaced = registry.assign("Official", AUTH_B, "a b");
        assertEquals("a_b", spaced.getName());
        assertEquals(offlineUuid("a_b"), spaced.getId());
    }

    @Test
    public void corruptFileIsBackedUpAndStartsEmpty() throws IOException {
        Path file = tempFile();
        Files.write(file, "{not json".getBytes(StandardCharsets.UTF_8));
        ProfileRegistry registry = new ProfileRegistry(file);
        GameProfile assigned = registry.assign("Official", AUTH_A, "Steve");
        assertEquals("Steve", assigned.getName());
        assertTrue(Files.exists(file.resolveSibling(file.getFileName() + ".corrupt")));
        UUID authB = UUID.randomUUID();
        assertNotEquals(assigned.getId(), registry.assign("LittleSkin", authB, "Steve").getId());
    }

    private static ProfileRegistry registry() throws IOException {
        return new ProfileRegistry(tempFile());
    }

    private static Path tempFile() throws IOException {
        return Files.createTempDirectory("multiyggdrasil-registry-test").resolve("profiles.json");
    }

    private static UUID offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }
}
