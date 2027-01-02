package com.qiushui1012.mod.multiyggdrasil.auth;

import com.mojang.authlib.GameProfile;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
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

    @Test
    public void remapsNewAccountByNameAndPersists() throws IOException {
        Path dir = Files.createTempDirectory("multiyggdrasil-registry-test");
        Path file = dir.resolve("profiles.json");
        Path remap = dir.resolve("multiyggdrasil-uuid-remap.json");
        UUID legacy = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
        Files.write(remap, ("{\"steve\": \"" + legacy + "\"}").getBytes(StandardCharsets.UTF_8));

        ProfileRegistry registry = new ProfileRegistry(file);
        GameProfile assigned = registry.assign("Official", AUTH_A, "Steve");
        assertEquals("Steve", assigned.getName());
        assertEquals(legacy, assigned.getId());
        assertTrue(registry.isAssigned(assigned));
        assertFalse(registry.isAssigned(new GameProfile(offlineUuid("Steve"), "Steve")));

        // 重映射一旦应用就写进登记表，删掉规则或重新加载后也不会回退
        Files.delete(remap);
        ProfileRegistry reloaded = new ProfileRegistry(file);
        assertEquals(legacy, reloaded.assign("Official", AUTH_A, "Steve").getId());
        assertTrue(reloaded.isAssigned(assigned));
    }

    @Test
    public void remapsExistingAccountOnNextLogin() throws IOException {
        Path dir = Files.createTempDirectory("multiyggdrasil-registry-test");
        Path file = dir.resolve("profiles.json");
        Path remap = dir.resolve("multiyggdrasil-uuid-remap.json");
        ProfileRegistry registry = new ProfileRegistry(file);
        GameProfile before = registry.assign("Official", AUTH_A, "Steve");
        assertEquals(offlineUuid("Steve"), before.getId());

        // 按当前离线 UUID 匹配已有账户
        UUID legacy = UUID.fromString("11111111-2222-3333-4444-555555555555");
        Files.write(remap, ("{\"" + before.getId() + "\": \"" + legacy + "\"}").getBytes(StandardCharsets.UTF_8));
        GameProfile after = registry.assign("Official", AUTH_A, "Steve");
        assertEquals(legacy, after.getId());
        assertEquals("Steve", after.getName());
        assertTrue(registry.isAssigned(after));
        assertFalse(registry.isAssigned(before));

        // 规则文件再次改动后，按新规则继续更新
        UUID newer = UUID.fromString("11111111-2222-3333-4444-666666666666");
        Files.write(remap, ("{\"steve\": \"" + newer + "\"}").getBytes(StandardCharsets.UTF_8));
        assertEquals(newer, registry.assign("Official", AUTH_A, "Steve").getId());
    }

    @Test
    public void remapsRenamedAccountAndRejectsUuidConflicts() throws IOException {
        Path dir = Files.createTempDirectory("multiyggdrasil-registry-test");
        Path file = dir.resolve("profiles.json");
        Path remap = dir.resolve("multiyggdrasil-uuid-remap.json");
        ProfileRegistry registry = new ProfileRegistry(file);
        GameProfile first = registry.assign("Official", AUTH_A, "Alex");
        GameProfile second = registry.assign("LittleSkin", AUTH_B, "Alex");
        assertEquals("Alex", first.getName());
        assertEquals("Alex1", second.getName());

        UUID legacy = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        Files.write(
            remap,
            ("{\"Alex1\": \"" + legacy + "\", \"Alex\": \"" + legacy + "\"}").getBytes(StandardCharsets.UTF_8)
        );
        // 先登记的 Alex 拿到目标 UUID，Alex1 与它冲突的规则被忽略并保持离线 UUID
        assertEquals(legacy, registry.assign("Official", AUTH_A, "Alex").getId());
        GameProfile secondAfter = registry.assign("LittleSkin", AUTH_B, "Alex");
        assertEquals("Alex1", secondAfter.getName());
        assertEquals(offlineUuid("Alex1"), secondAfter.getId());
    }

    @Test
    public void remapByAccountKeyAndInvalidRulesAreIgnored() throws IOException {
        Path dir = Files.createTempDirectory("multiyggdrasil-registry-test");
        Path file = dir.resolve("profiles.json");
        Path remap = dir.resolve("multiyggdrasil-uuid-remap.json");
        UUID legacy = UUID.fromString("22222222-3333-4444-5555-666666666666");
        Files.write(
            remap,
            ("{\"official|" + AUTH_A + "\": \"" + legacy + "\", \"bad\": \"not-a-uuid\"}")
                .getBytes(StandardCharsets.UTF_8)
        );
        ProfileRegistry registry = new ProfileRegistry(file);
        assertEquals(legacy, registry.assign("Official", AUTH_A, "Steve").getId());
        // 非法条目被忽略，其他账户仍按离线 UUID 分配
        GameProfile other = registry.assign("LittleSkin", AUTH_B, "Alex");
        assertEquals(offlineUuid("Alex"), other.getId());

        // 规则文件损坏时保留上一份有效规则，不影响登录
        Files.write(remap, "{broken".getBytes(StandardCharsets.UTF_8));
        assertEquals(other, registry.assign("LittleSkin", AUTH_B, "Alex"));
        assertEquals(legacy, registry.assign("Official", AUTH_A, "Steve").getId());
    }

    @Test
    public void cachesSourceByLoginNameAndPersists() throws IOException {
        Path file = tempFile();
        ProfileRegistry registry = new ProfileRegistry(file);
        assertEquals(Collections.emptyList(), registry.cachedSources("Nobody"));
        GameProfile official = registry.assign("Official", AUTH_A, "Bob");
        GameProfile renamed = registry.assign("LittleSkin", AUTH_B, "Bob");
        registry.assign("NMO", AUTH_C, "Alex");
        assertEquals("Bob", official.getName());
        assertEquals("Bob1", renamed.getName());

        // 按登录名匹配（不区分大小写），重名被改名的账户用原始登录名也能找回来源
        assertEquals(Arrays.asList("Official", "LittleSkin"), registry.cachedSources("bob"));
        assertEquals(Arrays.asList("Official", "LittleSkin"), registry.cachedSources("Bob"));
        assertEquals(Collections.singletonList("LittleSkin"), registry.cachedSources("Bob1"));
        assertEquals(Collections.singletonList("NMO"), registry.cachedSources("ALEX"));
        assertEquals(Collections.emptyList(), registry.cachedSources(null));

        // 重新加载后仍能按原始登录名找到来源
        ProfileRegistry reloaded = new ProfileRegistry(file);
        assertEquals(Arrays.asList("Official", "LittleSkin"), reloaded.cachedSources("bob"));
        assertEquals(Collections.singletonList("NMO"), reloaded.cachedSources("alex"));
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
