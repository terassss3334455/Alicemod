package net.teramods.alicemod.companion;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.teramods.alicemod.companion.network.CompanionGuardianNetwork;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;

/**
 * Independent startup-loaded Forge module for Princess summon delivery monitoring.
 * It runs in the same Minecraft JVM as the main mod; it never launches another
 * java.exe, attaches a Java Agent, opens sockets, or mutates world state off-thread.
 */
@Mod(AliceModCompanionMod.MODID)
public final class AliceModCompanionMod {
    public static final String MODID = "alicemod_companion";
    private static final Logger LOGGER = LoggerFactory.getLogger("AliceMOD-Companion");

    public AliceModCompanionMod() {
        // The main MOD grants only this exact loaded Companion artifact permission to
        // enter the narrow, synchronous Princess summon bridge. A package name or a
        // generic Companion-JAR allowlist is never sufficient for this registration.
        boolean ingressBound = bindMainIngress();
        if (ingressBound) {
            CompanionGuardianNetwork.enableMainIngress();
            FMLJavaModLoadingContext.get().getModEventBus().addListener(CompanionGuardianNetwork::commonSetup);
            MinecraftForge.EVENT_BUS.register(CompanionGuardianNetwork.class);
            LOGGER.info("[AliceMOD Companion] exact main-MOD ingress capability registered; guarded packet channel enabled.");
        } else {
            LOGGER.error("[AliceMOD Companion] main-MOD ingress registration failed; summon packet path disabled fail-closed. Reentry stop supervision remains available.");
        }
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
            if (ingressBound) {
                var clientModBus = FMLJavaModLoadingContext.get().getModEventBus();
                clientModBus.addListener(net.teramods.alicemod.companion.client.CompanionKeyMappings::register);
            }
            // Independent stop monitoring is retained even if the summon bridge is
            // unavailable; it never writes world state off-thread.
            net.teramods.alicemod.companion.client.CompanionClientEvents.register();
        });
        LOGGER.info("[AliceMOD Companion] in-process guardian started; external process launch and runtime Agent attach are not used.");
    }

    private static boolean bindMainIngress() {
        try {
            ClassLoader loader = AliceModCompanionMod.class.getClassLoader();
            Class<?> gate = Class.forName(
                    "net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate", true, loader);
            Method register = gate.getMethod("registerCompanionAnchor", Class.class);
            Object result = register.invoke(null, AliceModCompanionMod.class);
            return Boolean.TRUE.equals(result);
        } catch (Throwable failure) {
            LOGGER.error("[AliceMOD Companion] could not register exact CodeSource with main AliceMOD", failure);
            return false;
        }
    }
}
