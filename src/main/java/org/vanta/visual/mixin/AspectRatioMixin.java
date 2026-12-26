package org.vanta.visual.mixin;

import net.minecraft.client.render.GameRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.vanta.visual.VantaClickGuiScreen;

@Mixin(GameRenderer.class)
public class AspectRatioMixin {
    @Inject(method = "getBasicProjectionMatrix", at = @At("RETURN"), cancellable = true)
    private void vanta$applyAspectRatio(float fovDegrees, CallbackInfoReturnable<Matrix4f> cir) {
        if (!VantaClickGuiScreen.isEnabled("Aspect Ratio")) return;
        float ratioX = (float) Math.max(0.5, Math.min(2.0,
                VantaClickGuiScreen.getSlider("Aspect Ratio", "Width", 1.0)));
        float ratioY = (float) Math.max(0.5, Math.min(2.0,
                VantaClickGuiScreen.getSlider("Aspect Ratio", "Height", 1.0)));
        Matrix4f mat = cir.getReturnValue();
        if (mat != null) {
            mat.m00(mat.m00() * ratioX);
            mat.m11(mat.m11() * ratioY);
            cir.setReturnValue(mat);
        }
    }
}
