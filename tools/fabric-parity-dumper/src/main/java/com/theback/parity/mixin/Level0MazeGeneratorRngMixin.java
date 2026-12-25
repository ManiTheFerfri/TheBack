package com.theback.parity.mixin;

import com.sp.world.generation.maze_generator.Level0MazeGenerator;
import com.theback.parity.ParityRng;
import net.minecraft.util.math.random.Random;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = Level0MazeGenerator.class, remap = false)
public abstract class Level0MazeGeneratorRngMixin {
    @Redirect(
            method = "checkNeighbors",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/math/random/Random;create()Lnet/minecraft/util/math/random/Random;"
            ),
            remap = false
    )
    private Random parity$redirectRandomCreate() {
        return ParityRng.nextRandom();
    }
}
