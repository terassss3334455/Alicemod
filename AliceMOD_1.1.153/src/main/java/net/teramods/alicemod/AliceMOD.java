package net.teramods.alicemod;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.teramods.alicemod.block.AliceGraveBlock;
import net.teramods.alicemod.block.PrincessMatterBlock;
import net.teramods.alicemod.blockentity.AliceGraveBlockEntity;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.ForgeSpawnEggItem;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import net.teramods.alicemod.config.AliceConfig;
import net.teramods.alicemod.config.AliceAttributes;
import net.teramods.alicemod.entity.AliceEntity;
import net.teramods.alicemod.entity.AliceUltimateRailgunEntity;
import net.teramods.alicemod.entity.AliceAvatarEntity;
import net.teramods.alicemod.entity.AliceBossEntity;
import net.teramods.alicemod.entity.AliceEnergyBolt;
import net.teramods.alicemod.entity.AliceGraveEntity;
import net.teramods.alicemod.entity.BinahEntity;
import net.teramods.alicemod.entity.NamelessPrincessEntity;
import net.teramods.alicemod.entity.ReconstructedKinEntity;
import net.teramods.alicemod.entity.PrincessBlockShardEntity;
import net.teramods.alicemod.util.PrincessProjectileEntity;
import net.teramods.alicemod.item.AliceTabletItem;
import net.teramods.alicemod.item.NamelessAegisChestplate;
import net.teramods.alicemod.item.NamelessSovereignBladeItem;
import net.teramods.alicemod.item.DigitalSeveranceBladeItem;
import net.teramods.alicemod.item.AliceAvatarKeyItem;
import net.teramods.alicemod.item.BinahSummonItem;
import net.teramods.alicemod.item.HikariItem;
import net.teramods.alicemod.item.RecoveryTicketItem;
import net.teramods.alicemod.item.TreasureCacheItem;
import net.teramods.alicemod.menu.AliceTabletMenu;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.network.NamelessPrincessSummonNetwork;
import net.teramods.alicemod.particle.AliceParticleTypes;
import net.teramods.alicemod.sovereign.SovereignStartupDiagnostics;
import net.teramods.alicemod.runtime.AliceRuntime;
import net.teramods.alicemod.sovereign.NamelessPrincessAuthority;
import net.teramods.alicemod.uecs.UECS;
import net.teramods.alicemod.uecs.UecsConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.event.TickEvent;

@Mod(AliceMOD.MODID)
public final class AliceMOD {
    public static final String MODID = "alicemod";
    public static final Logger LOGGER = LogUtils.getLogger();
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MODID);
    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITY_TYPES = DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, MODID);
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, MODID);
    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(ForgeRegistries.MENU_TYPES, MODID);
    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MODID);
    public static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, MODID);

    // Stable recipe-type key for the sovereign forge and its JEI integration.
    // Avoid mutating the built-in recipe-type registry during mod-class initialization:
    // Forge may already have frozen that registry before this class is loaded.
    // RecipeManager groups recipes by this singleton, so custom recipes must return
    // this exact instance from Recipe#getType().
    public static final RecipeType<Recipe<?>> SOVEREIGN_FORGE_RECIPE_TYPE =
            new RecipeType<Recipe<?>>() {
                @Override
                public String toString() {
                    return MODID + ":sovereign_forge";
                }
            };
    public static final RegistryObject<SoundEvent> PRINCESS_RECONSTRUCT = SOUNDS.register("princess_reconstruct", () -> SoundEvent.createVariableRangeEvent(new net.minecraft.resources.ResourceLocation(MODID, "princess_reconstruct")));
    public static final RegistryObject<SoundEvent> PRINCESS_ERASURE = SOUNDS.register("princess_erasure", () -> SoundEvent.createVariableRangeEvent(new net.minecraft.resources.ResourceLocation(MODID, "princess_erasure")));
    public static final RegistryObject<SoundEvent> PRINCESS_CHARGE = SOUNDS.register("princess_charge", () -> SoundEvent.createVariableRangeEvent(new net.minecraft.resources.ResourceLocation(MODID, "princess_charge")));
    public static final RegistryObject<SoundEvent> PRINCESS_PHASE_SHIFT = SOUNDS.register("princess_phase_shift", () -> SoundEvent.createVariableRangeEvent(new net.minecraft.resources.ResourceLocation(MODID, "princess_phase_shift")));
    public static final RegistryObject<SoundEvent> PRINCESS_DISCHARGE = SOUNDS.register("princess_discharge", () -> SoundEvent.createVariableRangeEvent(new net.minecraft.resources.ResourceLocation(MODID, "princess_discharge")));
    public static final RegistryObject<SoundEvent> PRINCESS_KIN_ERUPT = SOUNDS.register("princess_kin_erupt", () -> SoundEvent.createVariableRangeEvent(new net.minecraft.resources.ResourceLocation(MODID, "princess_kin_erupt")));
    public static final RegistryObject<SoundEvent> PRINCESS_KIN_LASH = SOUNDS.register("princess_kin_lash", () -> SoundEvent.createVariableRangeEvent(new net.minecraft.resources.ResourceLocation(MODID, "princess_kin_lash")));
    public static final RegistryObject<SoundEvent> PRINCESS_KIN_CORE = SOUNDS.register("princess_kin_core", () -> SoundEvent.createVariableRangeEvent(new net.minecraft.resources.ResourceLocation(MODID, "princess_kin_core")));
    public static final RegistryObject<SoundEvent> PRINCESS_ELEMENTAL = SOUNDS.register("princess_elemental", () -> SoundEvent.createVariableRangeEvent(new net.minecraft.resources.ResourceLocation(MODID, "princess_elemental")));
    public static final RegistryObject<SoundEvent> PRINCESS_DANMAKU = SOUNDS.register("princess_danmaku", () -> SoundEvent.createVariableRangeEvent(new net.minecraft.resources.ResourceLocation(MODID, "princess_danmaku")));
    public static final RegistryObject<SoundEvent> PRINCESS_METEOR = SOUNDS.register("princess_meteor", () -> SoundEvent.createVariableRangeEvent(new net.minecraft.resources.ResourceLocation(MODID, "princess_meteor")));

    public static final RegistryObject<EntityType<AliceEntity>> ALICE = ENTITY_TYPES.register("alice", () -> EntityType.Builder.of(AliceEntity::new, MobCategory.CREATURE)
            .sized(0.62f, 1.82f).clientTrackingRange(12).updateInterval(2).build("alicemod:alice"));
    public static final RegistryObject<EntityType<AliceBossEntity>> ALICE_BOSS = ENTITY_TYPES.register("alice_boss", () ->
            EntityType.Builder.<AliceBossEntity>of(AliceBossEntity::new, MobCategory.MONSTER)
                    .sized(0.62F, 1.82F).clientTrackingRange(24).updateInterval(1).build("alicemod:alice_boss"));
    public static final RegistryObject<EntityType<AliceAvatarEntity>> ALICE_AVATAR = ENTITY_TYPES.register("alice_avatar", () ->
            EntityType.Builder.<AliceAvatarEntity>of(AliceAvatarEntity::new, MobCategory.MISC)
                    .sized(0.62F, 1.82F).clientTrackingRange(24).updateInterval(1).build("alicemod:alice_avatar"));
    public static final RegistryObject<EntityType<AliceUltimateRailgunEntity>> ALICE_ULTIMATE_RAILGUN = ENTITY_TYPES.register("alice_ultimate_railgun", () ->
            EntityType.Builder.<AliceUltimateRailgunEntity>of(AliceUltimateRailgunEntity::new, MobCategory.MISC)
                    .sized(0.2F, 0.2F).clientTrackingRange(32).updateInterval(1).build("alicemod:alice_ultimate_railgun"));
    public static final RegistryObject<EntityType<AliceEnergyBolt>> ENERGY_BOLT = ENTITY_TYPES.register("energy_bolt", () -> EntityType.Builder.<AliceEnergyBolt>of(AliceEnergyBolt::new, MobCategory.MISC)
            .sized(0.25f, 0.25f).clientTrackingRange(16).updateInterval(1).build("alicemod:energy_bolt"));
    // Retained as a compatibility fallback for old indexed graves from earlier development builds.
    public static final RegistryObject<EntityType<AliceGraveEntity>> GRAVE = ENTITY_TYPES.register("alice_grave", () -> EntityType.Builder.<AliceGraveEntity>of(AliceGraveEntity::new, MobCategory.MISC)
            .sized(0.8f, 1.2f).clientTrackingRange(8).updateInterval(20).build("alicemod:alice_grave"));
    public static final RegistryObject<EntityType<BinahEntity>> BINAH = ENTITY_TYPES.register("binah", () -> EntityType.Builder.<BinahEntity>of(BinahEntity::new, MobCategory.MONSTER)
            .sized(1.0F, 1.0F).clientTrackingRange(32).updateInterval(1).fireImmune().build("alicemod:binah"));

    // The Nameless Princess is intentionally not given a spawn egg or any natural spawn placement.
    // Compatibility type for the GeckoLib CUSTOM-particle render carrier only.
    // It is not a combat actor, has no spawn egg, and server joins are cancelled.
    public static final RegistryObject<EntityType<NamelessPrincessEntity>> NAMELESS_PRINCESS = ENTITY_TYPES.register("nameless_princess",
            () -> EntityType.Builder.<NamelessPrincessEntity>of(NamelessPrincessEntity::new, MobCategory.MISC)
                    .sized(0.01F, 0.01F).clientTrackingRange(1).updateInterval(20).fireImmune().noSave().build("alicemod:nameless_princess"));
    public static final RegistryObject<EntityType<ReconstructedKinEntity>> RECONSTRUCTED_KIN = ENTITY_TYPES.register("reconstructed_kin",
            () -> EntityType.Builder.<ReconstructedKinEntity>of(ReconstructedKinEntity::new, MobCategory.MONSTER)
                    .sized(1.8F, 2.25F).clientTrackingRange(48).updateInterval(1).fireImmune().build("alicemod:reconstructed_kin"));
    public static final RegistryObject<EntityType<PrincessProjectileEntity>> PRINCESS_PROJECTILE = ENTITY_TYPES.register("princess_projectile",
            () -> EntityType.Builder.<PrincessProjectileEntity>of(PrincessProjectileEntity::new, MobCategory.MISC)
                    .sized(0.45F, 0.45F).clientTrackingRange(64).updateInterval(1).fireImmune().build("alicemod:princess_projectile"));
    public static final RegistryObject<EntityType<PrincessBlockShardEntity>> PRINCESS_BLOCK_SHARD = ENTITY_TYPES.register("princess_block_shard",
            () -> EntityType.Builder.<PrincessBlockShardEntity>of(PrincessBlockShardEntity::new, MobCategory.MISC)
                    .sized(0.92F, 0.92F).clientTrackingRange(48).updateInterval(1).fireImmune().build("alicemod:princess_block_shard"));

    public static final RegistryObject<Block> GRAVE_BLOCK = BLOCKS.register("alice_grave", AliceGraveBlock::new);
    public static final RegistryObject<Block> PRINCESS_MATTER = BLOCKS.register("nameless_matter", PrincessMatterBlock::new);
    public static final RegistryObject<BlockEntityType<AliceGraveBlockEntity>> GRAVE_BLOCK_ENTITY = BLOCK_ENTITY_TYPES.register("alice_grave",
            () -> BlockEntityType.Builder.of(AliceGraveBlockEntity::new, GRAVE_BLOCK.get()).build(null));

    public static final RegistryObject<Item> TABLET = ITEMS.register("alice_tablet", () -> new AliceTabletItem(new Item.Properties().stacksTo(1).rarity(Rarity.RARE)));
    public static final RegistryObject<Item> HIKARI = ITEMS.register("hikari", () -> new HikariItem(new Item.Properties().stacksTo(1).durability(1561).rarity(Rarity.EPIC)));
    public static final RegistryObject<Item> SOVEREIGN_CORE = ITEMS.register("sovereign_core",
            () -> new Item(new Item.Properties().stacksTo(64).rarity(Rarity.EPIC)));
    // JEI catalyst token for the Sovereign Forge category. It is deliberately a separate
    // registry entry so the JEI integration never aliases an unrelated vanilla item.
    public static final RegistryObject<Item> SOVEREIGN_FORGE_ITEM = ITEMS.register("sovereign_forge",
            () -> new Item(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC)));
    public static final RegistryObject<Item> NAMELESS_AEGIS_CHESTPLATE = ITEMS.register("nameless_aegis_chestplate", () -> new NamelessAegisChestplate(new Item.Properties().rarity(Rarity.EPIC)));
    public static final RegistryObject<Item> NAMELESS_SOVEREIGN_BLADE = ITEMS.register("nameless_sovereign_blade",
            () -> new NamelessSovereignBladeItem(new Item.Properties().durability(8192).rarity(Rarity.EPIC)));
    public static final RegistryObject<Item> DIGITAL_SEVERANCE_BLADE = ITEMS.register("digital_severance_blade",
            () -> new DigitalSeveranceBladeItem(new Item.Properties().stacksTo(1).durability(8192).rarity(Rarity.EPIC)));
    public static final RegistryObject<Item> DIAMOND_ARCHIVE = ITEMS.register("blue_archive_diamond", () -> new Item(new Item.Properties().rarity(Rarity.RARE)));
    public static final RegistryObject<Item> ALICE_ELEPH = ITEMS.register("alice_eleph", () -> new Item(new Item.Properties().rarity(Rarity.EPIC)));
    public static final RegistryObject<Item> REPORT = ITEMS.register("report", () -> new Item(new Item.Properties().rarity(Rarity.COMMON)));
    public static final RegistryObject<Item> RECOVERY_TICKET = ITEMS.register("recovery_ticket", () -> new RecoveryTicketItem(new Item.Properties().stacksTo(16).rarity(Rarity.RARE)));
    public static final RegistryObject<Item> TREASURE_CACHE = ITEMS.register("treasure_cache", () -> new TreasureCacheItem(new Item.Properties().rarity(Rarity.RARE)));
    public static final RegistryObject<Item> SKILL_DISC = ITEMS.register("skill_disc", () -> new Item(new Item.Properties().rarity(Rarity.UNCOMMON)));
    public static final RegistryObject<Item> TECH_NOTE = ITEMS.register("tech_note", () -> new Item(new Item.Properties().rarity(Rarity.COMMON)));
    public static final RegistryObject<Item> TACTICAL_BD = ITEMS.register("tactical_bd", () -> new Item(new Item.Properties().rarity(Rarity.RARE)));
    public static final RegistryObject<Item> ANCIENT_ARTIFACT = ITEMS.register("ancient_artifact", () -> new Item(new Item.Properties().rarity(Rarity.EPIC)));
    public static final RegistryObject<Item> ARONA_COIN = ITEMS.register("arona_coin", () -> new Item(new Item.Properties().rarity(Rarity.UNCOMMON)));
    public static final RegistryObject<Item> ALICE_SPAWN_EGG = ITEMS.register("alice_spawn_egg", () -> new ForgeSpawnEggItem(ALICE, 0x243d68, 0x52d8f1, new Item.Properties().rarity(Rarity.RARE)));
    public static final RegistryObject<Item> ALICE_BOSS_SPAWN_EGG = ITEMS.register("alice_boss_spawn_egg", () ->
            new ForgeSpawnEggItem(ALICE_BOSS, 0x101b3f, 0x65eaff, new Item.Properties().rarity(Rarity.EPIC)));
    public static final RegistryObject<Item> ALICE_AVATAR_KEY = ITEMS.register("alice_avatar_key", () ->
            new AliceAvatarKeyItem(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC)));
    public static final RegistryObject<Item> BINAH_SPAWN_EGG = ITEMS.register("binah_spawn_egg", () -> new ForgeSpawnEggItem(BINAH, 0xE7E3D9, 0xF47A24, new Item.Properties().rarity(Rarity.EPIC)));
    public static final RegistryObject<Item> BINAH_CORE = ITEMS.register("binah_core", () -> new Item(new Item.Properties().stacksTo(16).rarity(Rarity.EPIC)));
    public static final RegistryObject<Item> BINAH_SUMMON_RELIC = ITEMS.register("binah_summon_relic",
            () -> new BinahSummonItem(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC)));
    public static final RegistryObject<Item> GRAVE_BLOCK_ITEM = ITEMS.register("alice_grave", () -> new BlockItem(GRAVE_BLOCK.get(), new Item.Properties().rarity(Rarity.EPIC)));

    public static final RegistryObject<CreativeModeTab> MAIN_TAB = TABS.register("main", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.alicemod.main"))
            .icon(() -> new ItemStack(TABLET.get()))
            .displayItems((parameters, output) -> ITEMS.getEntries().forEach(item -> output.accept(item.get())))
            .build());

    public static final RegistryObject<MenuType<AliceTabletMenu>> TABLET_MENU = MENUS.register("tablet", () -> IForgeMenuType.create(AliceTabletMenu::new));

    public AliceMOD() {
        // The main Forge MOD starts its own runtime as soon as Forge constructs
        // this entry point, before registries and gameplay hooks.
        try {
            AliceRuntime.onModConstructing();
            LOGGER.info("[AliceMOD Runtime] MOD_CONSTRUCTING mainJarStartup=ACTIVE");
        } catch (Throwable startupSignalFailure) {
            LOGGER.error("[AliceMOD Runtime] Early startup signal failed; normal MOD initialization continues",
                    startupSignalFailure);
        }

        // Pig2 performs loader-level work before this constructor. Record that state
        // before registering gameplay systems so support boundaries are explicit.
        SovereignStartupDiagnostics.inspectEarlyTransformers();

        IEventBus bus = FMLJavaModLoadingContext.get().getModEventBus();
        AliceAttributes.ATTRIBUTES.register(bus);
        BLOCKS.register(bus);
        ITEMS.register(bus);
        BLOCK_ENTITY_TYPES.register(bus);
        ENTITY_TYPES.register(bus);
        MENUS.register(bus);
        TABS.register(bus);
        SOUNDS.register(bus);
        AliceParticleTypes.PARTICLES.register(bus);
        AliceConfig.register();
        NetworkHandler.register();
        NamelessPrincessSummonNetwork.register();
        // UECS observes existing systems; it is not a dependency of their protection decisions.
        try {
            ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, UecsConfig.COMMON_SPEC, "uecs-common.toml");
            UECS.bootstrap();
        } catch (Throwable uecsBootstrapFailure) {
            // UECS is optional observation infrastructure; it must never prevent AliceMOD startup.
            LOGGER.warn("UECS bootstrap failed; all pre-existing AliceMOD gameplay and protection systems remain enabled",
                    uecsBootstrapFailure);
        }
        // Secondary tick path for environments where normal Mixin/event wiring is
        // partially filtered. The authority tick is idempotent per server tick.
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) {
                MinecraftServer server = event.getServer();
                NamelessPrincessAuthority.tickFromServerMixin(server);
                // Backup path in case the server tick redirect is unavailable. The
                // reentry service deduplicates by server instance + tick count.
                net.teramods.alicemod.sovereign.SovereignWorldReentryService.tick(server);
            }
        });
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, AliceConfig.COMMON_SPEC, "alicemod-common.toml");
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, AliceConfig.CLIENT_SPEC, "alicemod-client.toml");
    }
}
