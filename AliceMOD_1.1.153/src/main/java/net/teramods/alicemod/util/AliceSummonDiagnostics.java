package net.teramods.alicemod.util;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.fml.loading.FMLPaths;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;
import net.teramods.alicemod.entity.AliceEntity;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** End-to-end, read-only diagnostics for the Alice spawn egg and entity visibility pipeline. */
public final class AliceSummonDiagnostics {
    private static final Object FILE_LOCK = new Object();
    private static final String LOG_NAME = "alicemod-summon-debug.log";
    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final Set<String> ONCE = ConcurrentHashMap.newKeySet();

    private AliceSummonDiagnostics() {}

    public static boolean isEnabled() {
        try { return AliceConfig.SUMMON_PIPELINE_DIAGNOSTICS_ENABLED.get(); }
        catch (Throwable unavailableConfig) { return false; }
    }

    public static void log(String stage, String details) {
        if (!isEnabled()) return;
        String line = String.format(java.util.Locale.ROOT, "[%06d][%s][%s] %s",
                SEQUENCE.incrementAndGet(), Instant.now(), stage, details == null ? "" : details);
        AliceMOD.LOGGER.info("[AliceSummonDiag] {}", line);
        synchronized (FILE_LOCK) {
            try {
                Path path = logPath();
                Files.createDirectories(path.getParent());
                Files.writeString(path, line + System.lineSeparator(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
            } catch (IOException exception) {
                AliceMOD.LOGGER.error("[AliceSummonDiag] Could not write summon diagnostics file", exception);
            }
        }
    }

    public static void exception(String stage, String details, Throwable throwable) {
        if (!isEnabled()) return;
        StringWriter buffer = new StringWriter();
        throwable.printStackTrace(new PrintWriter(buffer));
        log(stage, details + System.lineSeparator() + buffer);
        AliceMOD.LOGGER.error("[AliceSummonDiag] {} - {}", stage, details, throwable);
    }

    public static String logPathText() { return logPath().toAbsolutePath().toString(); }
    private static Path logPath() { return FMLPaths.GAMEDIR.get().resolve("logs").resolve(LOG_NAME); }
    public static String shortId(UUID id) { return id == null ? "null" : id.toString().substring(0, 8); }
    public static String entityTypeId(EntityType<?> type) {
        return String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(type));
    }
    public static String fmt(double x, double y, double z) {
        return String.format(java.util.Locale.ROOT, "%.3f,%.3f,%.3f", x, y, z);
    }

    public static void player(String stage, Player player, String details) {
        if (!isEnabled()) return;
        if (player == null) {
            log(stage, "player=null " + details);
            return;
        }
        log(stage, "side=" + (player.level().isClientSide ? "CLIENT" : "SERVER")
                + " player=" + shortId(player.getUUID()) + " class=" + player.getClass().getName()
                + " level=" + player.level().dimension().location()
                + " pos=" + fmt(player.getX(), player.getY(), player.getZ())
                + " alive=" + player.isAlive() + " removed=" + player.isRemoved() + " " + details);
    }

    public static void entity(String stage, Entity entity, String details) {
        if (!isEnabled()) return;
        if (entity == null) {
            log(stage, "entity=null " + details);
            return;
        }
        String extra = "";
        if (entity instanceof AliceEntity alice) {
            extra = " owner=" + shortId(alice.getOwnerUUID())
                    + " health=" + alice.getHealth() + "/" + alice.getMaxHealth()
                    + " invisible=" + alice.isInvisible()
                    + " tick=" + alice.tickCount;
        }
        log(stage, "side=" + (entity.level().isClientSide ? "CLIENT" : "SERVER")
                + " entity=" + shortId(entity.getUUID()) + " id=" + entity.getId()
                + " type=" + entityTypeId(entity.getType())
                + " class=" + entity.getClass().getName()
                + " level=" + entity.level().dimension().location()
                + " pos=" + fmt(entity.getX(), entity.getY(), entity.getZ())
                + " alive=" + entity.isAlive() + " removed=" + entity.isRemoved()
                + extra + " " + details);
    }

    public static void once(String key, String stage, String details) {
        if (isEnabled() && ONCE.add(key)) log(stage, details);
    }

    public static void clientRender(AliceEntity alice) {
        if (!isEnabled()) return;
        once("render:" + alice.getUUID(), "CLIENT_RENDER_ENTER",
                "entity=" + shortId(alice.getUUID()) + " id=" + alice.getId()
                        + " invisible=" + alice.isInvisible() + " alive=" + alice.isAlive()
                        + " tick=" + alice.tickCount + " bbox=" + alice.getBoundingBox());
    }

    public static void clientEntityTick(AliceEntity alice) {
        if (!isEnabled()) return;
        if (alice.tickCount <= 2) {
            entity("CLIENT_ENTITY_TICK", alice, "bbox=" + alice.getBoundingBox());
        }
    }

    public static void serverEntityTick(AliceEntity alice) {
        if (!isEnabled()) return;
        if (alice.tickCount <= 2) {
            entity("SERVER_ENTITY_TICK", alice, "bbox=" + alice.getBoundingBox());
        }
    }

    public static int auditSpawnEgg(ServerPlayer player) {
        if (!isEnabled()) return 0;
        int flags = 0;
        log("SPAWN_AUDIT_BEGIN", "player=" + (player == null ? "null" : shortId(player.getUUID()))
                + " log=" + logPathText());
        boolean typePresent = AliceMOD.ALICE.isPresent();
        String typeId = typePresent ? entityTypeId(AliceMOD.ALICE.get()) : "missing";
        log("SPAWN_AUDIT_ENTITY_TYPE", "registryObjectPresent=" + typePresent
                + " type=" + typeId + " expected=alicemod:alice");
        if (!typePresent || !"alicemod:alice".equals(typeId)) flags++;

        boolean eggPresent = AliceMOD.ALICE_SPAWN_EGG.isPresent();
        String eggId = eggPresent ? String.valueOf(BuiltInRegistries.ITEM.getKey(AliceMOD.ALICE_SPAWN_EGG.get())) : "missing";
        String eggClass = eggPresent ? AliceMOD.ALICE_SPAWN_EGG.get().getClass().getName() : "missing";
        log("SPAWN_AUDIT_EGG_ITEM", "registryObjectPresent=" + eggPresent + " item=" + eggId
                + " class=" + eggClass + " expectedClass=AliceSpawnEggItem");
        if (!eggPresent || !eggClass.endsWith("AliceSpawnEggItem")) flags++;

        if (player != null) {
            int eggCount = 0;
            for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                var stack = player.getInventory().getItem(i);
                if (eggPresent && stack.is(AliceMOD.ALICE_SPAWN_EGG.get())) eggCount += stack.getCount();
            }
            log("SPAWN_AUDIT_PLAYER", "player=" + shortId(player.getUUID())
                    + " level=" + player.serverLevel().dimension().location()
                    + " pos=" + fmt(player.getX(), player.getY(), player.getZ())
                    + " eggCountInInventory=" + eggCount + " online=true");
            AABB scan = player.getBoundingBox().inflate(256.0);
            int nearCount = 0;
            for (AliceEntity alice : player.serverLevel().getEntitiesOfClass(AliceEntity.class, scan, e -> true)) {
                nearCount++;
                entity("SPAWN_AUDIT_NEARBY_ALICE", alice,
                        "distance=" + String.format(java.util.Locale.ROOT, "%.2f", player.distanceTo(alice)));
            }
            log("SPAWN_AUDIT_NEARBY_SUMMARY", "dimension=" + player.serverLevel().dimension().location()
                    + " aliceEntitiesWithin256=" + nearCount);
        }
        log("SPAWN_AUDIT_SUMMARY", "failureFlags=" + flags
                + " nextSteps=check_SPAWN_EGG_USE_BEGIN_END_then_SERVER_ENTITY_JOIN_then_CLIENT_ENTITY_JOIN_then_CLIENT_RENDER_ENTER");
        log("SPAWN_AUDIT_END", "failureFlags=" + flags);
        return flags;
    }
}
