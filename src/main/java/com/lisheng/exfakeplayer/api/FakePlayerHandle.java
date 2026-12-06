package com.lisheng.exfakeplayer.api;

import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.lisheng.exfakeplayer.server.action.ActionDispatcher;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/**
 * 单个虚拟玩家的公开操作句柄（供其他模组在 Java 代码中调用）。
 */
public final class FakePlayerHandle {

    private final FakePlayerController controller;

    FakePlayerHandle(FakePlayerController controller) {
        this.controller = controller;
    }

    public FakePlayerController internal() {
        return controller;
    }

    public String name() {
        return controller.name();
    }

    public java.util.UUID uuid() {
        return controller.uuid();
    }

    public ServerPlayer player() {
        return controller.player();
    }

    // ------------------------------------------------------------------
    // 按键
    // ------------------------------------------------------------------

    public ActionResult tapKey(FakeKey key) {
        return execute("key tap " + key.id());
    }

    public ActionResult holdKey(FakeKey key, int ticks) {
        return execute("key hold " + key.id() + " " + ticks);
    }

    public ActionResult pressKey(FakeKey key, int times, int intervalTicks) {
        return execute("key press " + key.id() + " " + times + " " + intervalTicks);
    }

    // ------------------------------------------------------------------
    // 常用动作
    // ------------------------------------------------------------------

    public ActionResult look(float yaw, float pitch) {
        return execute("look " + yaw + " " + pitch);
    }

    public ActionResult lookAt(net.minecraft.world.phys.Vec3 target) {
        return execute("lookat " + target.x + " " + target.y + " " + target.z);
    }

    public ActionResult moveTo(net.minecraft.world.phys.Vec3 target) {
        return execute("move " + target.x + " " + target.y + " " + target.z);
    }

    public ActionResult mine(net.minecraft.core.BlockPos pos) {
        return execute("mine " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
    }

    public ActionResult mineLooking() {
        return execute("mine");
    }

    public ActionResult useItemInAir() {
        return execute("use");
    }

    public ActionResult useItemHeld(int ticks) {
        return execute("use " + ticks);
    }

    public ActionResult useOn(net.minecraft.core.BlockPos pos) {
        return execute("useon " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
    }

    public ActionResult attackLooking() {
        return execute("attack");
    }

    public ActionResult attackEntity(net.minecraft.world.entity.Entity entity) {
        return execute("attack " + entity.getStringUUID());
    }

    public ActionResult interactLooking() {
        return execute("interact");
    }

    public ActionResult selectSlot(int slot) {
        return execute("slot " + slot);
    }

    public ActionResult drop(boolean all) {
        return execute(all ? "drop all" : "drop");
    }

    public ActionResult respawn() {
        return execute("respawn");
    }

    public ActionResult kill() {
        return execute("kill");
    }

    // ------------------------------------------------------------------
    // GUI
    // ------------------------------------------------------------------

    public ActionResult openCrafting() {
        return execute("openmenu crafting");
    }

    public ActionResult openBlock(net.minecraft.core.BlockPos pos) {
        return execute("openblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
    }

    public ActionResult clickSlot(int slot, String mode) {
        return execute("click " + slot + " " + mode);
    }

    public ActionResult placeRecipe(net.minecraft.resources.ResourceLocation recipeId, boolean shift) {
        return execute("recipe " + recipeId + " " + shift);
    }

    public ActionResult closeContainer() {
        return execute("close");
    }

    // ------------------------------------------------------------------
    // 信息 / dump
    // ------------------------------------------------------------------

    public ActionResult dump(String kind) {
        return execute("dump " + kind);
    }

    public ActionResult chat(String message) {
        return execute("chat " + message);
    }

    public ActionResult runCommand(String command) {
        return execute("cmd " + command);
    }

    /**
     * 执行任意动作（与命令/脚本相同的语法），例如：
     * execute("key hold forward 40")、execute("click 36 shift")。
     */
    public ActionResult execute(String actionLine) {
        List<String> tokens = com.lisheng.exfakeplayer.server.script.ScriptParser.tokenize(actionLine);
        if (tokens.isEmpty()) {
            return ActionResult.failed("empty action");
        }
        return ActionDispatcher.execute(controller, tokens.get(0),
                tokens.subList(1, tokens.size()), null);
    }

    /**
     * 异步动作（挖掘/使用等）带完成回调。
     */
    public ActionResult execute(String actionLine, java.util.function.Consumer<ActionResult> onComplete) {
        List<String> tokens = com.lisheng.exfakeplayer.server.script.ScriptParser.tokenize(actionLine);
        if (tokens.isEmpty()) {
            return ActionResult.failed("empty action");
        }
        return ActionDispatcher.execute(controller, tokens.get(0), tokens.subList(1, tokens.size()),
                onComplete == null ? null : onComplete::accept);
    }
}
