package com.theback.parity.mixin;

import com.sp.block.entity.DrawingMarkerBlockEntity;
import com.theback.parity.ParityRng;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.random.Random;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = DrawingMarkerBlockEntity.class, remap = false)
public abstract class DrawingMarkerBlockEntityRngMixin {
    @Redirect(
            method = "<init>",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/math/random/Random;create()Lnet/minecraft/util/math/random/Random;"
            ),
            remap = false
    )
    private Random parity$redirectRandomCreate() {
        return ParityRng.nextPendingMarkerRandom();
    }

    @Inject(method = "<init>", at = @At("RETURN"), remap = false)
    private void parity$commitMarkerPos(BlockPos pos, BlockState state, CallbackInfo ci) {
        ParityRng.commitPendingMarkerRandom(pos.getX(), pos.getY(), pos.getZ());
    }
}
