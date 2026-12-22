package net.teramods.alicemod.mixin;

import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only access to the two identifying components of vanilla ConfirmScreen. */
@Mixin(ConfirmScreen.class)
public interface SovereignConfirmScreenAccessor {
    @Accessor("message")
    Component alicemod$getMessage();

    @Accessor("yesButton")
    Component alicemod$getYesButton();
}
