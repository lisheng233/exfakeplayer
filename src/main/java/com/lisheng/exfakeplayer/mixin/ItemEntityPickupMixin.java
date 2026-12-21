package com.lisheng.exfakeplayer.mixin;

import com.lisheng.exfakeplayer.server.event.ServerEventLogger;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 物品拾取事件钩子（Fabric API 没有 pickup 事件）：{@code ItemEntity#playerTouch} 拾取成功时会 discard 实体
 * （并把被捡空的堆叠数量还原），这里对比前后状态：实体被移除或堆叠减少即记为 pickup。
 */
@Mixin(ItemEntity.class)
public abstract class ItemEntityPickupMixin {

    @Unique
    private ItemStack efp$stackBefore = ItemStack.EMPTY;

    @Inject(method = "playerTouch", at = @At("HEAD"))
    private void efp$beforeTouch(Player player, CallbackInfo ci) {
        ItemEntity self = (ItemEntity) (Object) this;
        this.efp$stackBefore = self.level().isClientSide() ? ItemStack.EMPTY : self.getItem().copy();
    }

    @Inject(method = "playerTouch", at = @At("RETURN"))
    private void efp$afterTouch(Player player, CallbackInfo ci) {
        ItemStack before = this.efp$stackBefore;
        if (before.isEmpty()) {
            return;
        }
        this.efp$stackBefore = ItemStack.EMPTY;
        ItemEntity self = (ItemEntity) (Object) this;
        if (self.isRemoved()) {
            ServerEventLogger.recordPickup(player, before, before.getCount());
            return;
        }
        int after = self.getItem().getCount();
        int picked = before.getCount() - after;
        if (picked > 0) {
            ServerEventLogger.recordPickup(player, before, picked);
        }
    }
}
