package com.lisheng.exfakeplayer.mixin;

import com.lisheng.exfakeplayer.server.event.ServerEventLogger;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MerchantContainer;
import net.minecraft.world.inventory.MerchantResultSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 村民交易事件钩子（Fabric API 没有 trade 事件）：{@code MerchantResultSlot#onTake} 时读取当前激活交易记 trade。
 */
@Mixin(MerchantResultSlot.class)
public abstract class MerchantResultSlotMixin {

    @Shadow
    @Final
    private MerchantContainer slots;

    @Shadow
    @Final
    private Merchant merchant;

    @Inject(method = "onTake", at = @At("HEAD"))
    private void efp$onTake(Player player, ItemStack stack, CallbackInfo ci) {
        if (player == null || player.level().isClientSide()) {
            return;
        }
        MerchantOffer offer = this.slots.getActiveOffer();
        ItemStack result = offer != null ? offer.getResult() : stack;
        Entity villager = this.merchant instanceof Entity entity ? entity : null;
        ServerEventLogger.recordTrade(player, villager, result);
    }
}
