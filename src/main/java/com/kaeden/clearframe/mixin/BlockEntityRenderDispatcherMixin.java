package com.kaeden.clearframe.mixin;

import com.kaeden.clearframe.ClearframeClient;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockEntityRenderDispatcher.class)
public class BlockEntityRenderDispatcherMixin {
    /** Skip block entities (chests, signs, banners, ...) fully hidden behind solid blocks. Beacon beams etc. ("globally rendered") are never touched. */
    @Inject(method = "tryExtractRenderState", at = @At("HEAD"), cancellable = true)
    private void clearframe$occlusion(BlockEntity blockEntity, float partialTicks, ModelFeatureRenderer.CrumblingOverlay breakProgress,
                                      boolean isGloballyRendered, CallbackInfoReturnable<Object> cir) {
        if (isGloballyRendered || !ClearframeClient.shouldTestBlockEntities()) return;
        BlockPos pos = blockEntity.getBlockPos();
        if (ClearframeClient.culler().isBlockEntityCulled(pos.asLong(), pos)) {
            ClearframeClient.frameCulledBlockEntities++;
            cir.setReturnValue(null);
        }
    }
}
