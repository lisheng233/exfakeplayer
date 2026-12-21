package com.lisheng.exfakeplayer.mixin;

import com.lisheng.exfakeplayer.server.event.ServerEventLogger;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 方块放置事件钩子（Fabric API 没有 block place 事件）：
 * {@code BlockItem#place} 成功执行（consumesAction）后读取点击位置的方块状态并记 block_place。
 */
@Mixin(BlockItem.class)
public abstract class BlockItemPlaceMixin {

    @Inject(method = "place", at = @At("RETURN"))
    private void efp$afterPlace(BlockPlaceContext context, CallbackInfoReturnable<InteractionResult> cir) {
        InteractionResult result = cir.getReturnValue();
        if (result == null || !result.consumesAction()) {
            return;
        }
        Level level = context.getLevel();
        Player player = context.getPlayer();
        if (level == null || level.isClientSide() || player == null) {
            return;
        }
        BlockPos pos = context.getClickedPos();
        BlockState state = level.getBlockState(pos);
        if (!state.isAir()) {
            ServerEventLogger.recordBlockPlace(player, state, pos);
        }
    }
}
