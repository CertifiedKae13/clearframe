package com.kaeden.clearframe.mixin;

import com.kaeden.clearframe.ClearframeClient;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin {
    @Shadow public abstract <T extends Entity> EntityRenderer<? super T, ?> getRenderer(T entity);

    /** After vanilla's frustum/section checks pass, also drop entities that are fully behind solid blocks. */
    @Inject(method = "shouldRender", at = @At("RETURN"), cancellable = true)
    private <E extends Entity> void clearframe$occlusion(E entity, Frustum culler, double camX, double camY, double camZ,
                                                         float partialTicks, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() || !ClearframeClient.shouldTestEntity(entity)) return;
        AABB box = ((EntityRendererInvoker) (Object) this.getRenderer(entity)).clearframe$cullBox(entity, partialTicks).inflate(0.5);
        if (box.hasNaN() || box.getSize() == 0.0) return;
        if (ClearframeClient.culler().isEntityCulled(entity.getId(), box)) {
            ClearframeClient.frameCulledEntities++;
            cir.setReturnValue(false);
        }
    }
}
