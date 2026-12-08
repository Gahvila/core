package net.gahvila.gahvilacore.minestom.server.world;

import net.kyori.adventure.key.Key;
import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.block.BlockHandler;
import net.minestom.server.instance.block.BlockManager;
import net.minestom.server.tag.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.List;

/**
 * Registers Minestom {@link BlockHandler} implementations for vanilla Minecraft 26.3 block entities.
 *
 * <p>In Minestom, {@code AnvilLoader} loads block entity NBT onto {@code Block} instances, but
 * {@code ChunkData} only transmits NBT tags explicitly listed by {@link BlockHandler#getBlockEntityTags()}.
 * Registering these handlers ensures signs, hanging signs, skulls, banners, shelves, campfires,
 * chiseled bookshelves, lecterns, and containers transmit full visual NBT data to clients.</p>
 */
public final class VanillaBlockHandlers {

    private static final Logger LOGGER = LoggerFactory.getLogger(VanillaBlockHandlers.class);

    private VanillaBlockHandlers() {
    }

    public static void registerAll() {
        BlockManager bm = MinecraftServer.getBlockManager();

        // Signs & hanging signs (preserves front/back lines, colors, glow, waxed state)
        register(bm, "minecraft:sign", "front_text", "back_text", "is_waxed");
        register(bm, "minecraft:hanging_sign", "front_text", "back_text", "is_waxed");

        // Custom skulls / player heads (HeadDatabase textures, note block sound, custom name)
        register(bm, "minecraft:skull", "profile", "note_block_sound", "custom_name", "components");

        // Banners (custom patterns, custom name, item components)
        register(bm, "minecraft:banner", "patterns", "CustomName", "components");

        // Visual item-holding block entities
        register(bm, "minecraft:shelf", "Items", "align_items_to_bottom", "components");
        register(bm, "minecraft:campfire", "Items", "CookingTimes", "CookingTotalTimes", "components");
        register(bm, "minecraft:chiseled_bookshelf", "Items", "last_interacted_slot", "components");
        register(bm, "minecraft:lectern", "Book", "Page", "components");
        register(bm, "minecraft:brushable_block", "item", "components");
        register(bm, "minecraft:decorated_pot", "sherds", "item", "components");
        register(bm, "minecraft:jukebox", "RecordItem", "ticks_since_song_started", "components");
        register(bm, "minecraft:copper_golem_statue", "components");

        // Containers, workstations, and utility block entities
        register(bm, "minecraft:bed", "components");
        register(bm, "minecraft:barrel", "Items", "CustomName", "components");
        register(bm, "minecraft:chest", "Items", "CustomName", "components");
        register(bm, "minecraft:trapped_chest", "Items", "CustomName", "components");
        register(bm, "minecraft:ender_chest", "components");
        register(bm, "minecraft:shulker_box", "Items", "CustomName", "components");
        register(bm, "minecraft:furnace", "Items", "CustomName", "components");
        register(bm, "minecraft:smoker", "Items", "CustomName", "components");
        register(bm, "minecraft:blast_furnace", "Items", "CustomName", "components");
        register(bm, "minecraft:brewing_stand", "Items", "CustomName", "components");
        register(bm, "minecraft:hopper", "Items", "CustomName", "components");
        register(bm, "minecraft:dispenser", "Items", "CustomName", "components");
        register(bm, "minecraft:dropper", "Items", "CustomName", "components");
        register(bm, "minecraft:crafter", "Items", "disabled_slots", "triggered", "components");
        register(bm, "minecraft:enchanting_table", "CustomName", "components");
        register(bm, "minecraft:beacon", "primary_effect", "secondary_effect", "Levels", "CustomName", "components");
        register(bm, "minecraft:bell", "components");
        register(bm, "minecraft:beehive", "bees", "flower_pos", "components");
        register(bm, "minecraft:comparator", "OutputSignal", "components");
        register(bm, "minecraft:daylight_detector", "components");
        register(bm, "minecraft:conduit", "Target", "components");
        register(bm, "minecraft:mob_spawner", "SpawnData", "Delay", "components");
        register(bm, "minecraft:trial_spawner", "spawn_data", "ominous", "components");
        register(bm, "minecraft:vault", "shared_data", "components");
        register(bm, "minecraft:sculk_sensor", "components");
        register(bm, "minecraft:calibrated_sculk_sensor", "components");
        register(bm, "minecraft:sculk_shrieker", "components");
        register(bm, "minecraft:sculk_catalyst", "components");
        register(bm, "minecraft:creaking_heart", "components");
        register(bm, "minecraft:command_block", "Command", "CustomName", "components");
        register(bm, "minecraft:structure_block", "name", "mode", "components");
        register(bm, "minecraft:jigsaw", "name", "target", "pool", "components");
        register(bm, "minecraft:end_gateway", "Age", "ExactTeleport", "ExitPortal", "components");
        register(bm, "minecraft:end_portal", "components");
        register(bm, "minecraft:piston", "blockState", "facing", "progress", "extending", "source");

        LOGGER.info("[World] Registered vanilla BlockEntity handlers.");
    }

    private static void register(BlockManager bm, String id, String... clientTagKeys) {
        Key key = Key.key(id);
        List<Tag<?>> tags = List.of(clientTagKeys).stream()
                .<Tag<?>>map(Tag::NBT)
                .toList();
        BlockHandler singleton = new StaticBlockEntityHandler(key, tags);
        bm.registerHandler(key, () -> singleton);
    }

    private record StaticBlockEntityHandler(Key key, Collection<Tag<?>> clientTags) implements BlockHandler {
        @Override
        public Key getKey() {
            return key;
        }

        @Override
        public Collection<Tag<?>> getBlockEntityTags() {
            return clientTags;
        }

        @Override
        public boolean onInteract(Interaction interaction) {
            return true;
        }
    }
}
