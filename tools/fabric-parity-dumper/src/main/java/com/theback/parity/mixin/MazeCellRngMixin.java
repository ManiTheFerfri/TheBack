package com.theback.parity.mixin;

import com.sp.world.generation.maze_generator.cells.MazeCell;
import com.theback.parity.ParityRng;
import net.minecraft.util.math.random.Random;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = MazeCell.class, remap = false)
public abstract class MazeCellRngMixin {
    @Redirect(
            method = {"drawWallsWithDoors", "drawWalls"},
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
