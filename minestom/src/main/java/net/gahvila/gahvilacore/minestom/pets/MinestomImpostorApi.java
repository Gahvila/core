package net.gahvila.gahvilacore.minestom.pets;

import net.gahvila.gahvilacore.minestom.GahvilaCoreMinestom;
import net.gahvila.gahvilacore.pets.PetRegistry;
import net.gahvila.gahvilacore.pets.impostor.ImpostorDisplayRig;
import net.gahvila.gahvilacore.pets.impostor.ImpostorModelData;
import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;
import net.minestom.server.instance.Instance;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Public Minestom API facade exposing GahvilaCore's shared 2.5D impostor model loader,
 * multi-LOD display rig renderer, spatial humming manager, and pet registry to external
 * Minestom plugins such as {@code Aula}.
 */
public final class MinestomImpostorApi {

    private final @Nullable GahvilaCoreMinestom core;
    private final MinestomImpostorPacketBackend packetBackend = new MinestomImpostorPacketBackend();
    private final Map<Instance, MinestomImpostorWorldView> worldViewCache = new WeakHashMap<>();

    public MinestomImpostorApi(@Nullable GahvilaCoreMinestom core) {
        this.core = core;
    }

    public @Nullable ImpostorModelData loadDefaultRemModel(@Nullable Path dataDir) {
        return ImpostorModelData.loadDefaultRem(dataDir);
    }

    public @Nullable ImpostorModelData loadModel(@Nullable Path externalPath, String classpathResource) {
        return ImpostorModelData.loadWithFallback(
                externalPath, classpathResource, ImpostorModelData.class.getClassLoader()
        );
    }

    public ImpostorDisplayRig createRig(ImpostorModelData model) {
        return new ImpostorDisplayRig(model, packetBackend);
    }

    public synchronized ImpostorWorldView wrapInstance(Instance instance) {
        return worldViewCache.computeIfAbsent(instance, MinestomImpostorWorldView::new);
    }

    public MinestomImpostorPacketBackend getPacketBackend() {
        return packetBackend;
    }

    public MinestomPetHummingManager createRemHummingManager(Path dataFolder) {
        return MinestomPetHummingManager.forRem(dataFolder, core);
    }

    public MinestomPetHummingManager createHummingManager(
            Path dataFolder,
            String songsSubdir,
            String classpathPrefix,
            List<String> bundledSongs
    ) {
        return new MinestomPetHummingManager(dataFolder, core, songsSubdir, classpathPrefix, bundledSongs);
    }

    public PetRegistry getPetRegistry() {
        return PetRegistry.getDefault();
    }
}
