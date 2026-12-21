package com.lisheng.exfakeplayer.api;

import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.lisheng.exfakeplayer.server.action.ActionDispatcher;
import com.lisheng.exfakeplayer.server.script.ScriptParser;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** 单个虚拟玩家的公开操作句柄。 */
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

    public UUID uuid() {
        return controller.uuid();
    }

    public EntityPlayerMP player() {
        return controller.player();
    }

    public ActionResult tapKey(FakeKey key) {
        return execute("key tap " + key.id());
    }

    public ActionResult holdKey(FakeKey key, int ticks) {
        return execute("key hold " + key.id() + " " + ticks);
    }

    public ActionResult pressKey(FakeKey key, int times, int intervalTicks) {
        return execute("key press " + key.id() + " " + times + " " + intervalTicks);
    }

    public ActionResult look(float yaw, float pitch) {
        return execute("look " + yaw + " " + pitch);
    }

    public ActionResult lookAt(Vec3d target) {
        return execute("lookat " + target.x + " " + target.y + " " + target.z);
    }

    public ActionResult moveTo(Vec3d target) {
        return execute("move " + target.x + " " + target.y + " " + target.z);
    }

    public ActionResult mine(BlockPos pos) {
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

    public ActionResult useOn(BlockPos pos) {
        return execute("useon " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
    }

    public ActionResult attackLooking() {
        return execute("attack");
    }

    public ActionResult attackEntity(net.minecraft.entity.Entity entity) {
        return execute("attack " + entity.getUniqueID());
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

    public ActionResult openCrafting() {
        return execute("openmenu crafting");
    }

    public ActionResult openBlock(BlockPos pos) {
        return execute("openblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
    }

    public ActionResult clickSlot(int slot, String mode) {
        return execute("click " + slot + " " + mode);
    }

    public ActionResult closeContainer() {
        return execute("close");
    }

    public ActionResult dump(String kind) {
        return execute("dump " + kind);
    }

    public ActionResult chat(String message) {
        return execute("chat " + message);
    }

    public ActionResult runCommand(String command) {
        return execute("cmd " + command);
    }

    public ActionResult execute(String actionLine) {
        List<String> tokens = ScriptParser.tokenize(actionLine);
        if (tokens.isEmpty()) {
            return ActionResult.failed("empty action");
        }
        return ActionDispatcher.execute(controller, tokens.get(0), tokens.subList(1, tokens.size()), null);
    }

    public ActionResult execute(String actionLine, Consumer<ActionResult> onComplete) {
        List<String> tokens = ScriptParser.tokenize(actionLine);
        if (tokens.isEmpty()) {
            return ActionResult.failed("empty action");
        }
        final Consumer<ActionResult> cb = onComplete;
        return ActionDispatcher.execute(controller, tokens.get(0), tokens.subList(1, tokens.size()),
                cb == null ? null : new com.lisheng.exfakeplayer.server.action.PlayerActions.Completion() {
                    @Override
                    public void onComplete(ActionResult result) {
                        cb.accept(result);
                    }
                });
    }
}
