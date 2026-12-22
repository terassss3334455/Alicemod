package net.teramods.alicemod.mixin;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.teramods.alicemod.command.NamelessPrincessCommand;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reinstalls the Princess commands after the vanilla/Forge dispatcher is built.
 * external event transformations explicitly preserves constructor-targeted @Inject handlers, making
 * this a separate path from its Forge RegisterCommandsEvent listener filtering.
 */
@Pseudo
@Mixin(value = Commands.class, priority = 3000)
public abstract class NamelessPrincessCommandBootstrapMixin {
    @Shadow @Final private CommandDispatcher<CommandSourceStack> dispatcher;

    @Inject(method = "<init>", at = @At("TAIL"), require = 0)
    private void alicemod$registerPrincessCommandsAfterDispatcherConstruction(CallbackInfo ci) {
        NamelessPrincessCommand.registerFallback(dispatcher);
    }
}
