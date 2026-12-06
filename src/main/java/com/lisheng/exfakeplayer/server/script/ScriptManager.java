package com.lisheng.exfakeplayer.server.script;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.util.ExFileUtils;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 每服务器一个的脚本运行管理器。
 * 脚本目录：&lt;serverDir&gt;/exfakeplayer/scripts/*.exfp
 * 结果目录：&lt;serverDir&gt;/exfakeplayer/scripts/results
 */
public final class ScriptManager {

    private static final Map<MinecraftServer, ScriptManager> INSTANCES = new IdentityHashMap<>();

    private final MinecraftServer server;
    private final Map<String, ScriptRunner> running = new LinkedHashMap<>();
    private final Deque<ScriptRunner> finished = new ArrayDeque<>();
    private int counter;

    private ScriptManager(MinecraftServer server) {
        this.server = server;
    }

    public static synchronized ScriptManager get(MinecraftServer server) {
        return INSTANCES.computeIfAbsent(server, ScriptManager::new);
    }

    public static synchronized void onServerStopped(MinecraftServer server) {
        ScriptManager manager = INSTANCES.remove(server);
        if (manager != null) {
            manager.shutdown();
        }
    }

    public MinecraftServer server() {
        return server;
    }

    public Path baseDirectory() {
        return Path.of(this.server.getServerDirectory().getAbsolutePath(), "exfakeplayer", "scripts");
    }

    public Path resultsDirectory() {
        return ExFileUtils.ensureDir(this.baseDirectory().resolve("results"));
    }

    public List<String> listScripts() {
        List<String> names = new ArrayList<>();
        Path dir = this.baseDirectory();
        if (!Files.isDirectory(dir)) {
            return names;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.exfp")) {
            for (Path path : stream) {
                names.add(path.getFileName().toString());
            }
        } catch (IOException e) {
            ExFakePlayerMod.LOGGER.error("Could not list scripts", e);
        }
        names.sort(String::compareTo);
        return names;
    }

    /**
     * 读取脚本文件（限制在脚本目录内，防路径穿越）。
     */
    public String readScript(String fileName) throws IOException {
        String safe = fileName.replaceAll("[^a-zA-Z0-9._-]", "");
        if (!safe.equals(fileName)) {
            throw new IOException("invalid script name: " + fileName);
        }
        Path file = this.baseDirectory().resolve(safe);
        if (!Files.isRegularFile(file)) {
            throw new IOException("script not found: " + safe);
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    public ScriptRunner run(String scriptName, String source, CommandSourceStack initiator,
                            boolean failFast, int maxTicks) throws ScriptParser.ScriptException {
        List<ScriptParser.ScriptOp> ops = ScriptParser.parse(source);
        String safeName = scriptName.replaceAll("[^a-zA-Z0-9._-]", "_");
        String runId = safeName + "_" + (++this.counter);
        ScriptRunner runner = new ScriptRunner(this, runId, scriptName, ops, initiator, failFast, maxTicks);
        this.running.put(runId, runner);
        ExFakePlayerMod.LOGGER.info("[script] started {} ({} ops)", runId, ops.size());
        return runner;
    }

    public void tick() {
        for (ScriptRunner runner : new ArrayList<>(this.running.values())) {
            try {
                runner.tick();
            } catch (Throwable t) {
                ExFakePlayerMod.LOGGER.error("Script {} tick failed", runner.runId(), t);
                runner.requestStop();
            }
        }
    }

    public boolean stop(String runId) {
        ScriptRunner runner = this.running.get(runId);
        if (runner == null) {
            return false;
        }
        runner.requestStop();
        return true;
    }

    public void stopAll() {
        for (ScriptRunner runner : new ArrayList<>(this.running.values())) {
            runner.requestStop();
        }
    }

    public Collection<ScriptRunner> running() {
        return new ArrayList<>(this.running.values());
    }

    public List<ScriptRunner> finished() {
        return new ArrayList<>(this.finished);
    }

    void onFinished(ScriptRunner runner) {
        this.running.remove(runner.runId());
        this.finished.addFirst(runner);
        while (this.finished.size() > 50) {
            this.finished.removeLast();
        }
    }

    public void shutdown() {
        this.stopAll();
        this.running.clear();
    }

    void writeLog(Path file, List<String> lines) {
        ExFileUtils.writeString(file, String.join(System.lineSeparator(), lines) + System.lineSeparator());
    }
}
