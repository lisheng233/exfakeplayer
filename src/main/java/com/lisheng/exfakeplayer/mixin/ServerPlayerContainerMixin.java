package com.lisheng.exfakeplayer.mixin;

import com.lisheng.exfakeplayer.server.event.ServerEventLogger;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.OptionalInt;

/**
 * 容器开关事件钩子（Fabric API 没有 container open/close 事件）：
 * {@code ServerPlayer#openMenu} 返回成功时记 container_open，{@code doCloseContainer} 头部记 container_close。
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerContainerMixin {

    @Inject(method = "openMenu", at = @At("RETURN"))
    private void efp$afterOpenMenu(MenuProvider provider, CallbackInfoReturnable<OptionalInt> cir) {
        OptionalInt result = cir.getReturnValue();
        if (result == null || result.isEmpty()) {
            return;
        }
        ServerPlayer self = (ServerPlayer) (Object) this;
        AbstractContainerMenu menu = self.containerMenu;
        if (menu != null && menu != self.inventoryMenu) {
            ServerEventLogger.recordContainerOpen(self, menu);
        }
    }

    @Inject(method = "doCloseContainer", at = @At("HEAD"))
    private void efp$beforeCloseContainer(CallbackInfo ci) {
        ServerPlayer self = (ServerPlayer) (Object) this;
        AbstractContainerMenu menu = self.containerMenu;
        if (menu != null && menu != self.inventoryMenu) {
            ServerEventLogger.recordContainerClose(self, menu);
        }
    }
}
