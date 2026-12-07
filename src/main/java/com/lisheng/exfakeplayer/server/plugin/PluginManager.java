package com.lisheng.exfakeplayer.server.plugin;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin;
import com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPluginEvent;
import com.lisheng.exfakeplayer.api.test.TestActionHandler;
import com.lisheng.exfakeplayer.api.test.TestAssertHandler;
import com.lisheng.exfakeplayer.api.test.TestCaptureHandler;
import com.lisheng.exfakeplayer.api.test.TestContext;
import com.lisheng.exfakeplayer.api.test.TestExtensions;
import com.lisheng.exfakeplayer.api.test.TestFixtureHandler;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.lisheng.exfakeplayer.server.integration.FabaoTestPlugin;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.ModList;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;

/**
 * 测试扩展插件注册表：ServiceLoader + Forge 事件 + 内置集成插件统一加载。
 * 注册发生在 FMLCommonSetup 阶段（服务器启动前），运行期只读。
 */
public final class PluginManager {

    private static final Map<String, TestActionHandler> ACTIONS = new LinkedHashMap<>();
    private static final Map<String, TestAssertHandler> ASSERTIONS = new LinkedHashMap<>();
    private static final Map<String, TestCaptureHandler> CAPTURES = new LinkedHashMap<>();
    private static final Map<String, TestFixtureHandler> FIXTURES = new LinkedHashMap<>();
    private static final Set<String> LOADED_IDS = new LinkedHashSet<>();
    private static boolean bootstrapped;

    private PluginManager() {
    }

    public static synchronized void bootstrap() {
        if (bootstrapped) {
            return;
        }
        bootstrapped = true;
        try {
            for (ExFakePlayerTestPlugin plugin : ServiceLoader.load(
                    ExFakePlayerTestPlugin.class, ExFakePlayerTestPlugin.class.getClassLoader())) {
                load(plugin, "ServiceLoader");
            }
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.warn("[efp] ServiceLoader scan for test plugins failed", t);
        }
        if (ModList.get().isLoaded("fabaokuozhan")) {
            load(new FabaoTestPlugin(), "built-in");
        } else {
            ExFakePlayerMod.LOGGER.info("[efp] fabaokuozhan not loaded; fabao test plugin skipped");
        }
    }

    /**
     * 在 ServerStartingEvent（FORGE 总线已经 start）阶段发布插件注册事件。
     * 注意：FMLCommonSetupEvent 阶段 FORGE 总线尚未 start，post 会被静默丢弃。
     */
    public static synchronized void postPluginEvent() {
        try {
            boolean canceled = MinecraftForge.EVENT_BUS.post(new ExFakePlayerTestPluginEvent(
                    plugin -> load(plugin, "Forge event")));
            ExFakePlayerMod.LOGGER.info("[efp] posted ExFakePlayerTestPluginEvent (canceled={})", canceled);
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.error("[efp] posting ExFakePlayerTestPluginEvent failed", t);
        }
        ExFakePlayerMod.LOGGER.info("[efp] test plugin registry ready: {} actions, {} assertions,"
                        + " {} capture prefixes, {} fixtures",
                ACTIONS.size(), ASSERTIONS.size(), CAPTURES.size(), FIXTURES.size());
    }

    private static void load(@Nullable ExFakePlayerTestPlugin plugin, String via) {
        if (plugin == null) {
            return;
        }
        String id;
        try {
            id = plugin.id();
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.error("[efp] test plugin ({}) failed to provide id", via, t);
            return;
        }
        if (id == null || id.isBlank()) {
            ExFakePlayerMod.LOGGER.warn("[efp] test plugin ({}) has a blank id, skipped", via);
            return;
        }
        synchronized (PluginManager.class) {
            if (!LOADED_IDS.add(id.toLowerCase(Locale.ROOT))) {
                ExFakePlayerMod.LOGGER.info("[efp] test plugin '{}' already loaded ({}), skipping duplicate",
                        id, via);
                return;
            }
        }
        TestExtensions extensions = new TestExtensions();
        try {
            plugin.register(extensions);
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.error("[efp] test plugin '{}' ({}) failed to register", id, via, t);
            return;
        }
        try {
            merge(extensions);
            ExFakePlayerMod.LOGGER.info("[efp] loaded test plugin '{}' via {} ({} actions, {} assertions,"
                            + " {} captures, {} fixtures)",
                    id, via, extensions.actions().size(), extensions.assertions().size(),
                    extensions.captures().size(), extensions.fixtures().size());
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.error("[efp] test plugin '{}' entries rejected: {}", id, t.getMessage(), t);
        }
    }

    private static synchronized void merge(TestExtensions extensions) {
        for (String name : extensions.actions().keySet()) {
            if (ACTIONS.containsKey(name)) {
                throw new IllegalStateException("duplicate action '" + name + "'");
            }
        }
        for (String name : extensions.assertions().keySet()) {
            if (ASSERTIONS.containsKey(name)) {
                throw new IllegalStateException("duplicate assertion '" + name + "'");
            }
        }
        for (String prefix : extensions.captures().keySet()) {
            if (CAPTURES.containsKey(prefix)) {
                throw new IllegalStateException("duplicate capture prefix '" + prefix + "'");
            }
        }
        for (String name : extensions.fixtures().keySet()) {
            if (FIXTURES.containsKey(name)) {
                throw new IllegalStateException("duplicate fixture '" + name + "'");
            }
        }
        ACTIONS.putAll(extensions.actions());
        ASSERTIONS.putAll(extensions.assertions());
        CAPTURES.putAll(extensions.captures());
        FIXTURES.putAll(extensions.fixtures());
    }

    @Nullable
    public static TestActionHandler action(String name) {
        return ACTIONS.get(name.toLowerCase(Locale.ROOT));
    }

    @Nullable
    public static TestAssertHandler assertion(String name) {
        return ASSERTIONS.get(name.toLowerCase(Locale.ROOT));
    }

    @Nullable
    public static TestFixtureHandler fixture(String name) {
        return FIXTURES.get(name.toLowerCase(Locale.ROOT));
    }

    /**
     * 按最长前缀匹配 capture 提供器；无匹配返回 null。
     */
    @Nullable
    public static String captureValue(FakePlayerController controller, String field) {
        String lower = field.toLowerCase(Locale.ROOT);
        String bestPrefix = null;
        TestCaptureHandler best = null;
        for (Map.Entry<String, TestCaptureHandler> entry : CAPTURES.entrySet()) {
            String prefix = entry.getKey();
            if (lower.startsWith(prefix) && (bestPrefix == null || prefix.length() > bestPrefix.length())) {
                bestPrefix = prefix;
                best = entry.getValue();
            }
        }
        if (best == null) {
            return null;
        }
        ServerPlayer player = controller.player();
        TestContext context = new TestContext(controller.server(), player, player.createCommandSourceStack());
        String value = best.capture(context, field.substring(bestPrefix.length()));
        if (value == null) {
            throw new IllegalStateException("capture provider '" + bestPrefix + "' returned null");
        }
        return value;
    }

    public static TestContext contextFor(FakePlayerController controller) {
        ServerPlayer player = controller.player();
        return new TestContext(controller.server(), player, player.createCommandSourceStack());
    }

    public static TestContext contextFor(MinecraftServer server,
                                         @Nullable CommandSourceStack source,
                                         @Nullable ServerPlayer player) {
        CommandSourceStack effective = source != null ? source : server.createCommandSourceStack();
        return new TestContext(server, player, effective);
    }
}
